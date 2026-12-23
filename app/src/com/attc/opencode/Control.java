package com.attc.opencode;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Phone-control policy for the "Attc Control" panel and the file the guest
 * MCP server and attc-ctl bridge read.
 *
 * Everything lives in SharedPreferences; sync() mirrors the policy to
 * {@code <shared>/control.json}, which the guest sees at
 * {@code /root/attc/control.json}.
 */
public final class Control {

    public static final String PREFS = "settings";
    public static final String KEY_ENABLED = "ctl_enabled";
    public static final String KEY_MASK = "ctl_mask";
    public static final String KEY_DENY = "ctl_deny";
    public static final String KEY_TOOL = "ctl_tool_";

    public static final String GROUP_APPS = "apps";
    public static final String GROUP_UI = "ui";
    public static final String GROUP_INPUT = "input";
    public static final String GROUP_SCREEN = "screen";
    public static final String GROUP_SHELL = "shell";

    public static final String[] GROUPS = {
            GROUP_APPS, GROUP_UI, GROUP_INPUT, GROUP_SCREEN, GROUP_SHELL
    };

    public static final String DEFAULT_DENY =
            "rm -rf\npm uninstall\npm clear\nfactoryreset\nsettings put global\n";

    private Control() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_ENABLED, on).apply();
        sync(c);
    }

    public static boolean mask(Context c) {
        return prefs(c).getBoolean(KEY_MASK, true);
    }

    public static void setMask(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_MASK, on).apply();
        sync(c);
    }

    public static boolean toolEnabled(Context c, String group) {
        return prefs(c).getBoolean(KEY_TOOL + group, true);
    }

    public static void setToolEnabled(Context c, String group, boolean on) {
        prefs(c).edit().putBoolean(KEY_TOOL + group, on).apply();
        sync(c);
    }

    public static String denyList(Context c) {
        String value = prefs(c).getString(KEY_DENY, null);
        return value == null ? DEFAULT_DENY : value;
    }

    public static void setDenyList(Context c, String text) {
        prefs(c).edit().putString(KEY_DENY, text == null ? "" : text).apply();
        sync(c);
    }

    /** The rule that blocks this command, or null when it is allowed. */
    public static String deniedRule(Context c, String command) {
        if (command == null) {
            return null;
        }
        String lower = command.toLowerCase(Locale.US);
        for (String line : denyList(c).split("\n")) {
            String rule = line.trim().toLowerCase(Locale.US);
            if (!rule.isEmpty() && lower.contains(rule)) {
                return rule;
            }
        }
        return null;
    }

    /** True when a shell command must be refused by the execution rules. */
    public static boolean blocked(Context c, String command) {
        return deniedRule(c, command) != null;
    }

    /** Writes the policy the guest MCP server reads on every call. */
    public static void sync(Context c) {
        try {
            JSONObject root = new JSONObject();
            root.put("enabled", enabled(c));
            root.put("mask", mask(c));
            JSONObject tools = new JSONObject();
            for (String group : GROUPS) {
                tools.put(group, toolEnabled(c, group));
            }
            root.put("tools", tools);
            JSONArray deny = new JSONArray();
            for (String line : denyList(c).split("\n")) {
                String rule = line.trim();
                if (!rule.isEmpty()) {
                    deny.put(rule);
                }
            }
            root.put("deny", deny);
            File out = new File(Setup.STORAGE_DIR, "control.json");
            File parent = out.getParentFile();
            if (parent != null) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            byte[] data = root.toString(2).getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream os = new FileOutputStream(out)) {
                os.write(data);
            }
        } catch (Throwable t) {
            Logger.i("control: sync failed " + t);
        }
    }
}
