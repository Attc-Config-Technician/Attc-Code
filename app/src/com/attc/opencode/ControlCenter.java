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
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The "Control Center" settings page: phone-control switches, execution rules,
 * a custom model provider with live model discovery, skills and MCP servers.
 *
 * MainActivity opens it through ControlCenterActivity. Everything writes to
 * the normal "settings" preferences (and the guest opencode.json / skills
 * folders), then calls Control.sync() so the guest MCP server and attc-ctl
 * pick the policy up immediately.
 */
public final class ControlCenter {

    private static final String PREFS = "settings";

    private static final String P_PROVIDER_ON = "provider_enabled";
    private static final String P_PROVIDER_NAME = "provider_name";
    private static final String P_PROVIDER_BASE = "provider_base";
    private static final String P_PROVIDER_KEY = "provider_key";
    private static final String P_PROVIDER_MODEL = "provider_model";

    private ControlCenter() {
    }

    /** Builds the whole page. ControlCenterActivity shows it full screen. */
    static LinearLayout build(final Activity a) {
        final SharedPreferences prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Control.sync(a);

        LinearLayout box = column(a);

        section(a, box, "Android control (MCP)");
        CheckBox master = check(a, "Enable phone control", Control.enabled(a));
        master.setOnCheckedChangeListener((v, on) -> Control.setEnabled(a, on));
        box.addView(master);

        box.addView(item(a, "Shizuku: " + ShizukuHelper.status(), v -> {
            if (ShizukuHelper.granted()) {
                ShizukuHelper.grantOwnPermissions(a);
                Toast.makeText(a, "Permissions granted", Toast.LENGTH_SHORT).show();
            } else {
                ShizukuHelper.request(a);
            }
        }));

        box.addView(item(a, "Allowed tools…", v -> showTools(a)));
        box.addView(item(a, "Execution rules…", v -> showRules(a)));

        CheckBox mask = check(a, "Mask secrets in tool responses", Control.mask(a));
        mask.setOnCheckedChangeListener((v, on) -> Control.setMask(a, on));
        box.addView(mask);
        note(a, box, "Tools are exposed to the CLI through the MCP server "
                + "/root/attc/android-mcp.py. Execution rules also apply to attc-ctl.");

        section(a, box, "Model provider");
        box.addView(item(a, "Custom provider: " + providerLabel(prefs),
                v -> showProvider(a)));
        note(a, box, "Adds an OpenAI-compatible provider entry in opencode.json "
                + "and selects its model.");

        section(a, box, "Skills");
        box.addView(item(a, "Manage skills (" + skillNames().size() + ")…",
                v -> showSkills(a)));

        section(a, box, "Agents");
        box.addView(item(a, "Manage agents (" + agentNames(a).size() + ")…",
                v -> showAgents(a)));
        note(a, box, "Custom opencode agents (primary/subagent) with a prompt "
                + "imported from a shared file like ARGENT.txt.");

        section(a, box, "MCP servers");
        box.addView(item(a, "Manage MCP servers (" + mcpNames(a).size() + ")…",
                v -> showMcp(a)));

        section(a, box, "Terminal");
        box.addView(item(a, "Font size: " + Math.round(fontSize(a)) + " sp",
                v -> showFont(a)));
        note(a, box, "Pinching the terminal also changes this value.");

        return box;
    }

    // ------------------------------------------------------------------ tools

    private static void showTools(final Activity a) {
        LinearLayout box = column(a);
        final String[][] groups = {
                {Control.GROUP_APPS, "Applications (android_open, android_apps)"},
                {Control.GROUP_UI, "Interface (android_ui, tap_text, cursor, wait)"},
                {Control.GROUP_INPUT, "Input (tap, swipe, key, type)"},
                {Control.GROUP_SCREEN, "Screen (android_screen, android_screenshot)"},
                {Control.GROUP_SHELL, "Advanced shell (android_shell)"},
        };
        for (final String[] g : groups) {
            CheckBox box2 = check(a, g[1], Control.toolEnabled(a, g[0]));
            box2.setOnCheckedChangeListener((v, on) -> Control.setToolEnabled(a, g[0], on));
            box.addView(box2);
        }
        note(a, box, "Disabled tools disappear from tools/list and are refused on call.");
        showDialog(a, "Allowed tools", box);
    }

    private static void showRules(final Activity a) {
        LinearLayout box = column(a);
        note(a, box, "One rule per line. Any attc-ctl / android_shell command "
                + "containing a rule (case-insensitive) is refused.");
        final EditText edit = new EditText(a);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        edit.setText(Control.denyList(a));
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        edit.setMinLines(6);
        edit.setGravity(android.view.Gravity.TOP);
        box.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(a)
                .setTitle("Execution rules")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Save", (d, w) -> {
                    Control.setDenyList(a, edit.getText().toString());
                    Toast.makeText(a, "Rules saved", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // --------------------------------------------------------------- provider

    private static String providerLabel(SharedPreferences prefs) {
        if (!prefs.getBoolean(P_PROVIDER_ON, false)) {
            return "off";
        }
        String model = prefs.getString(P_PROVIDER_MODEL, "");
        return model.isEmpty() ? "on" : model;
    }

    private static void showProvider(final Activity a) {
        final SharedPreferences prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinearLayout box = column(a);

        final CheckBox on = check(a, "Enable custom provider (opencode)",
                prefs.getBoolean(P_PROVIDER_ON, false));
        box.addView(on);

        final EditText name = field(a, "Name (e.g. openrouter)", P_PROVIDER_NAME, prefs, "");
        final EditText base = field(a, "Base URL (e.g. https://openrouter.ai/api/v1)",
                P_PROVIDER_BASE, prefs, "");
        final EditText key = field(a, "API key", P_PROVIDER_KEY, prefs, "");
        final EditText model = field(a, "Model (e.g. deepseek/deepseek-chat)",
                P_PROVIDER_MODEL, prefs, "");
        box.addView(name);
        box.addView(base);
        box.addView(key);
        box.addView(model);

        box.addView(item(a, "Load models from API…", v -> fetchModels(a, model, base, key)));

        note(a, box, "Writes provider.<id> + model into "
                + "<rootfs>/root/.config/opencode/opencode.json. "
                + "Disabling removes the entry.");

        new AlertDialog.Builder(a)
                .setTitle("Custom provider")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Save", (d, w) -> {
                    prefs.edit()
                            .putBoolean(P_PROVIDER_ON, on.isChecked())
                            .putString(P_PROVIDER_NAME, name.getText().toString().trim())
                            .putString(P_PROVIDER_BASE, base.getText().toString().trim())
                            .putString(P_PROVIDER_KEY, key.getText().toString().trim())
                            .putString(P_PROVIDER_MODEL, model.getText().toString().trim())
                            .apply();
                    applyProvider(a);
                    Toast.makeText(a, "Provider saved", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Asks {base}/models and lets the user pick a model id. */
    private static void fetchModels(final Activity a, final EditText modelField,
            final EditText baseField, final EditText keyField) {
        final String base = baseField.getText().toString().trim();
        final String key = keyField.getText().toString().trim();
        if (base.isEmpty()) {
            Toast.makeText(a, "Base URL required", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(a, "Loading models…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final List<String> models = new ArrayList<>();
            String error = null;
            HttpURLConnection c = null;
            try {
                String url = base.endsWith("/") ? base + "models" : base + "/models";
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("Accept", "application/json");
                if (!key.isEmpty()) {
                    c.setRequestProperty("Authorization", "Bearer " + key);
                }
                int code = c.getResponseCode();
                InputStream in = code >= 200 && code < 300
                        ? c.getInputStream() : c.getErrorStream();
                String text = "";
                if (in != null) {
                    try (InputStream stream = in) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = stream.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                        text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                    }
                }
                if (code < 200 || code >= 300) {
                    error = "HTTP " + code;
                } else {
                    JSONObject root = new JSONObject(text);
                    JSONArray data = root.optJSONArray("data");
                    if (data == null) {
                        data = root.optJSONArray("models");
                    }
                    if (data != null) {
                        for (int i = 0; i < data.length(); i++) {
                            Object entry = data.opt(i);
                            String id = null;
                            if (entry instanceof JSONObject) {
                                JSONObject o = (JSONObject) entry;
                                id = o.optString("id", o.optString("name", ""));
                            } else if (entry instanceof String) {
                                id = (String) entry;
                            }
                            if (id != null && !id.isEmpty()) {
                                models.add(id);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                error = e.toString();
            } finally {
                if (c != null) {
                    c.disconnect();
                }
            }
            final String err = error;
            a.runOnUiThread(() -> {
                if (err != null) {
                    Toast.makeText(a, "Models failed: " + err, Toast.LENGTH_LONG).show();
                    return;
                }
                if (models.isEmpty()) {
                    Toast.makeText(a, "No models found", Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(a)
                        .setTitle("API models (" + models.size() + ")")
                        .setItems(models.toArray(new String[0]),
                                (d, which) -> modelField.setText(models.get(which)))
                        .setNegativeButton("Close", null)
                        .show();
            });
        }, "attc-models").start();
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
            note(a, box, "No skills yet. A skill is a folder with SKILL.md, "
                    + "copied to opencode and Claude Code.");
        }
        for (final String slug : names) {
            box.addView(item(a, slug, v -> new AlertDialog.Builder(a)
                    .setTitle("Delete skill " + slug + "?")
                    .setPositiveButton("Delete", (d, w) -> {
                        deleteTree(new File(skillsDir(), slug));
                        Toast.makeText(a, "Skill deleted", Toast.LENGTH_SHORT).show();
                        showSkills(a);
                    })
                    .setNegativeButton("Cancel", null)
                    .show()));
        }
        box.addView(item(a, "+ New skill", v -> showNewSkill(a)));
        showDialog(a, "Skills (" + names.size() + ")", box);
    }

    private static void showNewSkill(final Activity a) {
        LinearLayout box = column(a);
        final EditText name = new EditText(a);
        name.setHint("Skill name (e.g. pdf-tools)");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(name);
        final EditText content = new EditText(a);
        content.setHint("SKILL.md content");
        content.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        content.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        content.setMinLines(8);
        content.setGravity(android.view.Gravity.TOP);
        content.setText("# New skill\n\nUse when ...\n");
        box.addView(content);
        new AlertDialog.Builder(a)
                .setTitle("New skill")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Create", (d, w) -> {
                    String slug = slug(name.getText().toString().trim());
                    if (slug.isEmpty()) {
                        Toast.makeText(a, "Name required", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    writeFile(new File(new File(skillsDir(), slug), "SKILL.md"),
                            content.getText().toString());
                    syncSkills(a);
                    Logger.i("control: skill created " + slug);
                    showSkills(a);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ----------------------------------------------------------------- agents

    private static List<String> agentNames(Context c) {
        List<String> names = new ArrayList<>();
        JSONObject agents = readConfig(c).optJSONObject("agent");
        if (agents == null) {
            return names;
        }
        java.util.Iterator<String> it = agents.keys();
        while (it.hasNext()) {
            names.add(it.next());
        }
        return names;
    }

    private static void showAgents(final Activity a) {
        LinearLayout box = column(a);
        List<String> names = agentNames(a);
        if (names.isEmpty()) {
            note(a, box, "No custom agents yet.");
        }
        for (final String name : names) {
            box.addView(item(a, name, v -> new AlertDialog.Builder(a)
                    .setTitle("Delete agent " + name + "?")
                    .setPositiveButton("Delete", (d, w) -> {
                        JSONObject root = readConfig(a);
                        JSONObject agents = root.optJSONObject("agent");
                        if (agents != null) {
                            agents.remove(name);
                            writeConfig(a, root);
                        }
                        Toast.makeText(a, "Agent deleted", Toast.LENGTH_SHORT).show();
                        showAgents(a);
                    })
                    .setNegativeButton("Cancel", null)
                    .show()));
        }
        box.addView(item(a, "+ Add agent", v -> showNewAgent(a)));
        showDialog(a, "Agents (" + names.size() + ")", box);
    }

    private static void showNewAgent(final Activity a) {
        LinearLayout box = column(a);
        final EditText name = new EditText(a);
        name.setHint("Agent id (e.g. argent)");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(name);
        final EditText desc = new EditText(a);
        desc.setHint("Description (e.g. ARGENT)");
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(desc);
        final EditText promptFile = new EditText(a);
        promptFile.setHint("Prompt file (e.g. /storage/emulated/0/ARGENT.txt)");
        promptFile.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        promptFile.setText("/storage/emulated/0/ARGENT.txt");
        box.addView(promptFile);
        final EditText model = new EditText(a);
        model.setHint("Model (optional, e.g. attc-custom/deepseek-v4.1-flash)");
        model.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(model);
        final CheckBox primary = check(a, "Primary agent (shown in the agent picker)", true);
        box.addView(primary);
        note(a, box, "The prompt is read from the file when the agent is created "
                + "and written into opencode.json as agent.<id>. "
                + "Permissions: edit allow, bash allow.");
        new AlertDialog.Builder(a)
                .setTitle("New agent")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Create", (d, w) -> {
                    String id = slug(name.getText().toString().trim());
                    if (id.isEmpty()) {
                        Toast.makeText(a, "Name required", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String prompt = readFile(new File(promptFile.getText().toString().trim()));
                    if (prompt == null || prompt.trim().isEmpty()) {
                        Toast.makeText(a, "Prompt file not readable", Toast.LENGTH_LONG).show();
                        return;
                    }
                    try {
                        JSONObject root = readConfig(a);
                        JSONObject agents = root.optJSONObject("agent");
                        if (agents == null) {
                            agents = new JSONObject();
                        }
                        JSONObject agent = new JSONObject();
                        String d2 = desc.getText().toString().trim();
                        agent.put("description", d2.isEmpty() ? id : d2);
                        agent.put("mode", primary.isChecked() ? "primary" : "subagent");
                        agent.put("prompt", prompt);
                        String modelText = model.getText().toString().trim();
                        if (!modelText.isEmpty()) {
                            agent.put("model", modelText);
                        }
                        JSONObject permission = new JSONObject();
                        permission.put("edit", "allow");
                        permission.put("bash", "allow");
                        agent.put("permission", permission);
                        agents.put(id, agent);
                        root.put("agent", agents);
                        writeConfig(a, root);
                        Toast.makeText(a, "Agent " + id + " created", Toast.LENGTH_SHORT).show();
                        Logger.i("control: agent created " + id);
                    } catch (Exception e) {
                        Toast.makeText(a, "Failed: " + e, Toast.LENGTH_LONG).show();
                    }
                    showAgents(a);
                })
                .setNegativeButton("Cancel", null)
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
            note(a, box, "No MCP servers declared. The android server is managed "
                    + "by Attc Code.");
        }
        for (final String name : names) {
            box.addView(item(a, name, v -> new AlertDialog.Builder(a)
                    .setTitle("Delete MCP server " + name + "?")
                    .setPositiveButton("Delete", (d, w) -> {
                        JSONObject root = readConfig(a);
                        JSONObject mcp = root.optJSONObject("mcp");
                        JSONObject servers = mcp == null ? null : mcp.optJSONObject("servers");
                        if (servers != null) {
                            servers.remove(name);
                            writeConfig(a, root);
                        }
                        Toast.makeText(a, "Server deleted", Toast.LENGTH_SHORT).show();
                        showMcp(a);
                    })
                    .setNegativeButton("Cancel", null)
                    .show()));
        }
        box.addView(item(a, "+ Add MCP server", v -> showNewMcp(a)));
        showDialog(a, "MCP servers (" + names.size() + ")", box);
    }

    private static void showNewMcp(final Activity a) {
        LinearLayout box = column(a);
        final EditText name = new EditText(a);
        name.setHint("Name (e.g. filesystem)");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(name);
        final EditText cmd = new EditText(a);
        cmd.setHint("Command (e.g. npx -y @modelcontextprotocol/server-filesystem /root)");
        cmd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(cmd);
        note(a, box, "Written to mcp.servers.<name> with type=local, "
                + "disabled=false. The command is split on spaces.");
        new AlertDialog.Builder(a)
                .setTitle("New MCP server")
                .setView(new ScrollView(a) {{ addView(box); }})
                .setPositiveButton("Add", (d, w) -> {
                    String key = name.getText().toString().trim();
                    String line = cmd.getText().toString().trim();
                    if (key.isEmpty() || line.isEmpty()) {
                        Toast.makeText(a, "Name and command required", Toast.LENGTH_SHORT).show();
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
                        Toast.makeText(a, "Server added", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(a, "Failed: " + e, Toast.LENGTH_LONG).show();
                    }
                    showMcp(a);
                })
                .setNegativeButton("Cancel", null)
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
        label.setText("Size: " + Math.round(fontSize(a)) + " sp");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                label.setText("Size: " + (progress + 5) + " sp");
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
        note(a, box, "Applies the next time the terminal starts (or pinch the screen).");
        showDialog(a, "Font size", box);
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
                .setNegativeButton("Close", null)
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
