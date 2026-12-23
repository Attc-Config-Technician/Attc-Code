package com.attc.opencode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The "Attc Control" settings panel: phone-control switches, execution rules,
 * a custom model provider, skills and MCP servers.
 *
 * Everything writes to the normal "settings" preferences (and the guest
 * opencode.json / skills folders), then calls Control.sync() so the guest
 * MCP server and attc-ctl pick the policy up immediately.
 */
public final class ControlCenter {

    private static final String PREFS = "settings";

    // Custom provider preferences
    private static final String P_PROVIDER_ON = "provider_enabled";
    private static final String P_PROVIDER_NAME = "provider_name";
    private static final String P_PROVIDER_BASE = "provider_base";
    private static final String P_PROVIDER_KEY = "provider_key";
    private static final String P_PROVIDER_MODEL = "provider_model";

    private ControlCenter() {
    }

    // ------------------------------------------------------------------ entry

    static void show(final Activity a) {
        final SharedPreferences prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Control.sync(a);

        LinearLayout box = column(a);

        section(a, box, "Contrôle Android (MCP)");
        CheckBox master = check(a, "Activer le contrôle du téléphone", Control.enabled(a));
        master.setOnCheckedChangeListener((v, on) -> Control.setEnabled(a, on));
        box.addView(master);

        box.addView(item(a, "Shizuku : " + ShizukuHelper.status(), v -> {
            if (ShizukuHelper.granted()) {
                ShizukuHelper.grantOwnPermissions(a);
                Toast.makeText(a, "Permissions accordées", Toast.LENGTH_SHORT).show();
            } else {
                ShizukuHelper.request(a);
            }
        }));

        box.addView(item(a, "Outils autorisés…", v -> showTools(a)));
        box.addView(item(a, "Règles d'exécution…", v -> showRules(a)));

        CheckBox mask = check(a, "Masquer les secrets dans les réponses des outils",
                Control.mask(a));
        mask.setOnCheckedChangeListener((v, on) -> Control.setMask(a, on));
        box.addView(mask);
        note(a, box, "Les outils sont exposés au CLI via le serveur MCP "
                + "/root/attc/android-mcp.py. Les règles bloquent aussi attc-ctl.");

        section(a, box, "Modèle & fournisseur");
        box.addView(item(a, "Fournisseur personnalisé : " + providerLabel(prefs),
                v -> showProvider(a)));
        note(a, box, "Ajoute une entrée provider (API compatible OpenAI) dans "
                + "opencode.json et sélectionne son modèle.");

        section(a, box, "Skills");
        box.addView(item(a, "Gérer les skills (" + skillNames().size() + ")…",
                v -> showSkills(a)));

        section(a, box, "Serveurs MCP");
        box.addView(item(a, "Gérer les serveurs MCP (" + mcpNames(a).size() + ")…",
                v -> showMcp(a)));

        section(a, box, "Terminal");
        box.addView(item(a, "Taille de police : " + Math.round(fontSize(a)) + " sp",
                v -> showFont(a)));
        note(a, box, "Le pincement sur le terminal modifie aussi cette valeur.");

        showDialog(a, "Centre de contrôle", box);
    }

    // ------------------------------------------------------------------ tools

    private static void showTools(final Activity a) {
        LinearLayout box = column(a);
        final String[][] groups = {
                {Control.GROUP_APPS, "Applications (android_open, android_apps)"},
                {Control.GROUP_UI, "Interface (android_ui, tap_text, cursor, wait)"},
                {Control.GROUP_INPUT, "Entrées (tap, swipe, key, type)"},
                {Control.GROUP_SCREEN, "Écran (android_screen, android_screenshot)"},
                {Control.GROUP_SHELL, "Shell avancé (android_shell)"},
        };
        for (final String[] g : groups) {
            CheckBox box2 = check(a, g[1], Control.toolEnabled(a, g[0]));
            box2.setOnCheckedChangeListener((v, on) -> Control.setToolEnabled(a, g[0], on));
            box.addView(box2);
        }
        note(a, box, "Les outils désactivés disparaissent de tools/list et sont "
                + "refusés à l'appel.");
        showDialog(a, "Outils autorisés", box);
    }

    private static void showRules(final Activity a) {
        LinearLayout box = column(a);
        note(a, box, "Une règle par ligne. Une commande attc-ctl / android_shell "
                + "contenant une règle (insensible à la casse) est refusée.");
        final EditText edit = new EditText(a);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        edit.setText(Control.denyList(a));
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        edit.setMinLines(6);
        edit.setGravity(android.view.Gravity.TOP);
        box.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(a)
                .setTitle("Règles d'exécution")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Enregistrer", (d, w) -> {
                    Control.setDenyList(a, edit.getText().toString());
                    Toast.makeText(a, "Règles enregistrées", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // --------------------------------------------------------------- provider

    private static String providerLabel(SharedPreferences prefs) {
        if (!prefs.getBoolean(P_PROVIDER_ON, false)) {
            return "désactivé";
        }
        String model = prefs.getString(P_PROVIDER_MODEL, "");
        return model.isEmpty() ? "activé" : model;
    }

    private static void showProvider(final Activity a) {
        final SharedPreferences prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinearLayout box = column(a);

        final CheckBox on = check(a, "Activer le fournisseur personnalisé (opencode)",
                prefs.getBoolean(P_PROVIDER_ON, false));
        box.addView(on);

        final EditText name = field(a, "Nom (ex. openrouter)", P_PROVIDER_NAME, prefs, "");
        final EditText base = field(a, "Base URL (ex. https://openrouter.ai/api/v1)",
                P_PROVIDER_BASE, prefs, "");
        final EditText key = field(a, "API key", P_PROVIDER_KEY, prefs, "");
        final EditText model = field(a, "Modèle (ex. deepseek/deepseek-chat)",
                P_PROVIDER_MODEL, prefs, "");
        box.addView(name);
        box.addView(base);
        box.addView(key);
        box.addView(model);
        note(a, box, "Écrit provider.<id> + model dans "
                + "<rootfs>/root/.config/opencode/opencode.json. "
                + "Désactiver retire l'entrée.");

        new AlertDialog.Builder(a)
                .setTitle("Fournisseur personnalisé")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Enregistrer", (d, w) -> {
                    prefs.edit()
                            .putBoolean(P_PROVIDER_ON, on.isChecked())
                            .putString(P_PROVIDER_NAME, name.getText().toString().trim())
                            .putString(P_PROVIDER_BASE, base.getText().toString().trim())
                            .putString(P_PROVIDER_KEY, key.getText().toString().trim())
                            .putString(P_PROVIDER_MODEL, model.getText().toString().trim())
                            .apply();
                    applyProvider(a);
                    Toast.makeText(a, "Fournisseur enregistré", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private static EditText field(Activity a, String hint, String prefKey,
            SharedPreferences prefs, String fallback) {
        EditText edit = new EditText(a);
        edit.setHint(hint);
        edit.setText(prefs.getString(prefKey, fallback));
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        edit.setSingleLine(true);
        return edit;
    }

    private static void applyProvider(Context c) {
        SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        File cfg = opencodeConfig(c);
        String text = readFile(cfg);
        JSONObject root;
        try {
            root = (text == null || text.isEmpty()) ? new JSONObject() : new JSONObject(text);
        } catch (Exception e) {
            Logger.i("control: opencode.json parse failed " + e);
            return;
        }
        try {
            boolean on = prefs.getBoolean(P_PROVIDER_ON, false);
            String name = prefs.getString(P_PROVIDER_NAME, "").trim();
            String base = prefs.getString(P_PROVIDER_BASE, "").trim();
            String key = prefs.getString(P_PROVIDER_KEY, "").trim();
            String model = prefs.getString(P_PROVIDER_MODEL, "").trim();
            String id = slug(name.isEmpty() ? "custom" : name);
            JSONObject providers = root.optJSONObject("provider");
            if (providers == null) {
                providers = new JSONObject();
            }
            if (on && !base.isEmpty() && !model.isEmpty()) {
                JSONObject entry = new JSONObject();
                entry.put("npm", "@ai-sdk/openai-compatible");
                entry.put("name", name.isEmpty() ? id : name);
                JSONObject options = new JSONObject();
                options.put("baseURL", base);
                if (!key.isEmpty()) {
                    options.put("apiKey", key);
                }
                entry.put("options", options);
                JSONObject models = new JSONObject();
                JSONObject m = new JSONObject();
                m.put("name", model);
                models.put(model, m);
                entry.put("models", models);
                providers.put(id, entry);
                root.put("provider", providers);
                root.put("model", id + "/" + model);
            } else {
                providers.remove(id);
                if (root.optString("model", "").startsWith(id + "/")) {
                    root.remove("model");
                }
                if (providers.length() == 0) {
                    root.remove("provider");
                }
            }
            if (text == null || text.isEmpty()) {
                root.put("$schema", "https://opencode.ai/config.json");
            }
            writeFile(cfg, root.toString(2));
            Logger.i("control: provider " + (on ? "applied " : "removed ") + id);
        } catch (Exception e) {
            Logger.i("control: provider write failed " + e);
        }
    }

    // ----------------------------------------------------------------- skills

    private static File skillsDir() {
        return new File(Setup.STORAGE_DIR, "skills");
    }

    private static List<String> skillNames() {
        List<String> out = new ArrayList<>();
        File[] dirs = skillsDir().listFiles();
        if (dirs != null) {
            Arrays.sort(dirs);
            for (File d : dirs) {
                if (d.isDirectory() && new File(d, "SKILL.md").isFile()) {
                    out.add(d.getName());
                }
            }
        }
        return out;
    }

    /** Copies the shared skills into opencode's and Claude Code's skill dirs. */
    private static void syncSkills(Context c) {
        try {
            File root = new Setup(c).rootDir();
            File[] dirs = skillsDir().listFiles();
            if (dirs == null) {
                return;
            }
            for (File d : dirs) {
                if (!d.isDirectory()) {
                    continue;
                }
                String content = readFile(new File(d, "SKILL.md"));
                if (content == null) {
                    continue;
                }
                writeFile(new File(root, "root/.config/opencode/skills/" + d.getName()
                        + "/SKILL.md"), content);
                writeFile(new File(root, "root/.claude/skills/" + d.getName()
                        + "/SKILL.md"), content);
            }
        } catch (Exception e) {
            Logger.i("control: skills sync failed " + e);
        }
    }

    private static void showSkills(final Activity a) {
        syncSkills(a);
        LinearLayout box = column(a);
        List<String> names = skillNames();
        if (names.isEmpty()) {
            note(a, box, "Aucun skill. Un skill est un dossier avec SKILL.md, "
                    + "copié dans opencode et Claude Code.");
        }
        for (final String slug : names) {
            box.addView(item(a, slug, v -> new AlertDialog.Builder(a)
                    .setTitle("Supprimer le skill " + slug + " ?")
                    .setPositiveButton("Supprimer", (d, w) -> {
                        deleteTree(new File(skillsDir(), slug));
                        Toast.makeText(a, "Skill supprimé", Toast.LENGTH_SHORT).show();
                        showSkills(a);
                    })
                    .setNegativeButton("Annuler", null)
                    .show()));
        }
        box.addView(item(a, "+ Nouveau skill", v -> showNewSkill(a)));
        showDialog(a, "Skills (" + names.size() + ")", box);
    }

    private static void showNewSkill(final Activity a) {
        LinearLayout box = column(a);
        final EditText name = new EditText(a);
        name.setHint("Nom du skill (ex. pdf-tools)");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(name);
        final EditText content = new EditText(a);
        content.setHint("Contenu de SKILL.md");
        content.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        content.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        content.setMinLines(8);
        content.setGravity(android.view.Gravity.TOP);
        content.setText("# Nouveau skill\n\nUse when ...\n");
        box.addView(content);
        new AlertDialog.Builder(a)
                .setTitle("Nouveau skill")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Créer", (d, w) -> {
                    String slug = slug(name.getText().toString().trim());
                    if (slug.isEmpty()) {
                        Toast.makeText(a, "Nom requis", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    writeFile(new File(new File(skillsDir(), slug), "SKILL.md"),
                            content.getText().toString());
                    syncSkills(a);
                    Logger.i("control: skill created " + slug);
                    showSkills(a);
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // -------------------------------------------------------------------- mcp

    private static JSONObject readConfig(Context c) {
        String text = readFile(opencodeConfig(c));
        if (text == null || text.isEmpty()) {
            return new JSONObject();
        }
        try {
            return new JSONObject(text);
        } catch (Exception e) {
            Logger.i("control: config parse failed " + e);
            return new JSONObject();
        }
    }

    private static void writeConfig(Context c, JSONObject root) {
        try {
            writeFile(opencodeConfig(c), root.toString(2));
        } catch (Exception e) {
            Logger.i("control: config write failed " + e);
        }
    }

    private static List<String> mcpNames(Context c) {
        List<String> names = new ArrayList<>();
        JSONObject mcp = readConfig(c).optJSONObject("mcp");
        if (mcp == null) {
            return names;
        }
        JSONObject servers = mcp.optJSONObject("servers");
        if (servers == null) {
            return names;
        }
        java.util.Iterator<String> it = servers.keys();
        while (it.hasNext()) {
            names.add(it.next());
        }
        return names;
    }

    private static void showMcp(final Activity a) {
        LinearLayout box = column(a);
        List<String> names = mcpNames(a);
        if (names.isEmpty()) {
            note(a, box, "Aucun serveur MCP déclaré. Le serveur android est géré "
                    + "par Attc Code.");
        }
        for (final String name : names) {
            box.addView(item(a, name, v -> new AlertDialog.Builder(a)
                    .setTitle("Supprimer le serveur MCP " + name + " ?")
                    .setPositiveButton("Supprimer", (d, w) -> {
                        JSONObject root = readConfig(a);
                        JSONObject mcp = root.optJSONObject("mcp");
                        JSONObject servers = mcp == null ? null : mcp.optJSONObject("servers");
                        if (servers != null) {
                            servers.remove(name);
                            writeConfig(a, root);
                        }
                        Toast.makeText(a, "Serveur supprimé", Toast.LENGTH_SHORT).show();
                        showMcp(a);
                    })
                    .setNegativeButton("Annuler", null)
                    .show()));
        }
        box.addView(item(a, "+ Ajouter un serveur MCP", v -> showNewMcp(a)));
        showDialog(a, "Serveurs MCP (" + names.size() + ")", box);
    }

    private static void showNewMcp(final Activity a) {
        LinearLayout box = column(a);
        final EditText name = new EditText(a);
        name.setHint("Nom (ex. filesystem)");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(name);
        final EditText cmd = new EditText(a);
        cmd.setHint("Commande (ex. npx -y @modelcontextprotocol/server-filesystem /root)");
        cmd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(cmd);
        note(a, box, "Ajouté dans mcp.servers.<nom> avec type=local, "
                + "disabled=false. La commande est découpée sur les espaces.");
        new AlertDialog.Builder(a)
                .setTitle("Nouveau serveur MCP")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Ajouter", (d, w) -> {
                    String key = name.getText().toString().trim();
                    String line = cmd.getText().toString().trim();
                    if (key.isEmpty() || line.isEmpty()) {
                        Toast.makeText(a, "Nom et commande requis", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        JSONObject root = readConfig(a);
                        JSONObject mcp = root.optJSONObject("mcp");
                        if (mcp == null) {
                            mcp = new JSONObject();
                        }
                        JSONObject servers = mcp.optJSONObject("servers");
                        if (servers == null) {
                            servers = new JSONObject();
                        }
                        JSONObject entry = new JSONObject();
                        entry.put("type", "local");
                        JSONArray parts = new JSONArray();
                        for (String part : line.split("\\s+")) {
                            if (!part.isEmpty()) {
                                parts.put(part);
                            }
                        }
                        entry.put("command", parts);
                        entry.put("disabled", false);
                        servers.put(key, entry);
                        mcp.put("servers", servers);
                        root.put("mcp", mcp);
                        writeConfig(a, root);
                        Toast.makeText(a, "Serveur ajouté", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(a, "Échec : " + e, Toast.LENGTH_LONG).show();
                    }
                    showMcp(a);
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // --------------------------------------------------------------- terminal

    private static float fontSize(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getFloat("font_sp", 13f);
    }

    private static void showFont(final Activity a) {
        final SharedPreferences prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinearLayout box = column(a);
        final TextView label = new TextView(a);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final SeekBar bar = new SeekBar(a);
        bar.setMax(25); // 5..30 sp
        bar.setProgress(Math.round(fontSize(a)) - 5);
        label.setText("Taille : " + Math.round(fontSize(a)) + " sp");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                label.setText("Taille : " + (progress + 5) + " sp");
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
                prefs.edit().putFloat("font_sp", b.getProgress() + 5).apply();
            }
        });
        box.addView(label);
        box.addView(bar);
        note(a, box, "Prend effet au prochain démarrage du terminal (ou par "
                + "pincement sur l'écran).");
        showDialog(a, "Taille de police", box);
    }

    // ------------------------------------------------------------------ utils

    private static File opencodeConfig(Context c) {
        File root = new Setup(c).rootDir();
        return new File(new File(new File(root, "root"), ".config"),
                "opencode/opencode.json");
    }

    private static String slug(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String lower = input.toLowerCase(Locale.US).trim();
        boolean dash = false;
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) {
                sb.append(ch);
                dash = false;
            } else if (!dash && sb.length() > 0) {
                sb.append('-');
                dash = true;
            }
        }
        String out = sb.toString();
        while (out.endsWith("-")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteTree(k);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String readFile(File f) {
        if (f == null || !f.isFile()) {
            return null;
        }
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeFile(File f, String text) {
        try {
            File parent = f.getParentFile();
            if (parent != null) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Logger.i("control: write " + f + " failed " + e);
        }
    }

    private static void showDialog(Activity a, String title, LinearLayout box) {
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setView(scroll)
                .setNegativeButton("Fermer", null)
                .show();
    }

    private static LinearLayout column(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(c, 20);
        box.setPadding(pad, dp(c, 8), pad, dp(c, 4));
        return box;
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    private static void section(Context c, LinearLayout box, String title) {
        TextView view = new TextView(c);
        view.setText(title);
        view.setTextColor(0xFFE6EDF3);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        view.setPadding(0, dp(c, 18), 0, dp(c, 2));
        box.addView(view);
    }

    private static void note(Context c, LinearLayout box, String text) {
        TextView view = new TextView(c);
        view.setText(text);
        view.setTextColor(0xFF7D8B99);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        box.addView(view);
    }

    private static TextView item(Context c, String label, View.OnClickListener click) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(0xFF9FD8FF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setPadding(0, dp(c, 14), 0, dp(c, 14));
        t.setOnClickListener(click);
        return t;
    }

    private static CheckBox check(Context c, String label, boolean value) {
        CheckBox box = new CheckBox(c);
        box.setText(label);
        box.setTextColor(0xFFE6EDF3);
        box.setChecked(value);
        return box;
    }
}
