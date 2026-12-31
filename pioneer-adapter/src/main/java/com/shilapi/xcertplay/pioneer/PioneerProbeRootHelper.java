package com.shilapi.xcertplay.pioneer;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;


/**
 * Probe-only root actions inside the unified root service. Fixed, bounded and short-lived;
 * the shell command text comes from the probe app over the versioned IPC, never from the
 * car UI or any external input.
 */
public final class PioneerProbeRootHelper {
    private static final int MAX_OUTPUT = 64 * 1024;

    static JSONObject runTask(String action, String command, String arg) throws Exception {
        if (android.os.Process.myUid() != 0) throw new SecurityException("Root service required");
        PioneerRootSessionHelper.checkTask();
        switch (action == null ? "" : action) {
            case "BOOT_STATE":
                java.lang.reflect.Method getBootProperty = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class);
                return new JSONObject()
                    .put("bootCompleted", "1".equals(getBootProperty.invoke(null, "sys.boot_completed", "")))
                    .put("animationStopped", "stopped".equals(getBootProperty.invoke(null, "init.svc.bootanim", "")));
            case "DESKTOP_STATE":
                return desktopState();
            case "WIFI_STA_ON":
                return staOn();
            case "WIFI_STA_OFF":
                return staOff();
            case "WIFI_POLICY":
                return wifiPolicy(arg);
            case "SHELL":
                requireCommand(command);
                return new JSONObject().put("output", shell(command, 60_000));
            case "ADB_TCP":
                String adbResult = shell(
                    "[ \"$(getprop ro.adb.secure)\" = 1 ] && setprop service.adb.tcp.port 5555 && "
                    + "if [ \"$(getprop init.svc.adbd)\" = running ]; then setprop ctl.restart adbd; "
                    + "else setprop ctl.start adbd; fi && echo ADB_TCP_REQUESTED", 5_000);
                if (!adbResult.trim().endsWith("ADB_TCP_REQUESTED")) {
                    throw new java.io.IOException("Authenticated Wi-Fi ADB start not confirmed");
                }
                return new JSONObject().put("requested", true);
            case "PM_INSTALL":
                if (arg == null || arg.length() > 256 || !arg.matches("^/data/[A-Za-z0-9/_.-]+\\.apk$")) {
                    throw new IllegalArgumentException("invalid apk path");
                }
                return new JSONObject().put("output", shell("pm install -r " + arg, 240_000));
            case "REBOOT":
                new Thread(() -> {
                    try {
                        Thread.sleep(800);
                        Runtime.getRuntime().exec(new String[]{"reboot"});
                    } catch (Exception ignored) {
                    }
                }, "pioneer-probe-reboot").start();
                return new JSONObject().put("reboot", "scheduled");
            default:
                throw new IllegalArgumentException("unknown probe action");
        }
    }

    /** Read-only boot gate; no Activity launch, HOME injection or hardware mutations. */
    private static JSONObject desktopState() throws Exception {
        android.content.Context context = PioneerVpnPermissionHelper.systemContext();
        android.content.Intent home = new android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_HOME);
        org.json.JSONArray homes = new org.json.JSONArray();
        java.util.Set<String> candidates = new java.util.HashSet<>();
        for (android.content.pm.ResolveInfo item : context.getPackageManager().queryIntentActivities(home, 0)) {
            if (item.activityInfo == null) continue;
            String component = new android.content.ComponentName(item.activityInfo.packageName,
                item.activityInfo.name).flattenToShortString();
            candidates.add(component); homes.put(component);
        }
        // Verified from this head unit's home.odex: the 813 desktop has the same full-view
        // desktop/shortcut structure, but is not the activity resolved by CATEGORY_HOME.
        if (candidates.contains("jp.pioneer.ceam.home/.screens.screen.MM_07_02_01")) {
            android.content.ComponentName earlyHome = new android.content.ComponentName("jp.pioneer.ceam.home",
                "jp.pioneer.ceam.home.screens.screen.MM_07_02_01_813");
            try {
                android.content.pm.ActivityInfo info = context.getPackageManager().getActivityInfo(earlyHome, 0);
                if (info.enabled) { candidates.add(earlyHome.flattenToShortString()); homes.put(earlyHome.flattenToShortString()); }
            } catch (android.content.pm.PackageManager.NameNotFoundException absentOnOtherFirmware) { /* Normal HOME still applies. */ }
        }
        android.app.ActivityManager am = (android.app.ActivityManager) context.getSystemService(android.content.Context.ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
        android.content.ComponentName top = tasks.isEmpty() ? null : tasks.get(0).topActivity;
        String component = top == null ? "" : top.flattenToShortString();
        android.os.PowerManager power = (android.os.PowerManager) context.getSystemService(android.content.Context.POWER_SERVICE);
        android.app.KeyguardManager keyguard = (android.app.KeyguardManager) context.getSystemService(android.content.Context.KEYGUARD_SERVICE);
        java.lang.reflect.Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class);
        String boot = (String)get.invoke(null, "sys.boot_completed", "");
        String animation = (String)get.invoke(null, "init.svc.bootanim", "");
        String windows = "";
        if (top != null && candidates.contains(component) && top.getPackageName().matches("[A-Za-z0-9_.]+")) {
            PioneerRootSessionHelper.checkTask();
            // Keep focus and the HOME window in the same bounded snapshot without relying on
            // optional package filtering in the firmware's dumpsys implementation.
            windows = commandOutput(new String[]{"/system/bin/dumpsys", "window", "windows"}, 3_000, 512 * 1024);
        }
        return new JSONObject().put("top", component).put("homes", homes)
            .put("bootCompleted", "1".equals(boot)).put("animationStopped", "stopped".equals(animation))
            .put("interactive", power.isInteractive()).put("locked", keyguard.isKeyguardLocked())
            .put("windows", windows);
    }

    /** Called only after AP-off confirmation by the probe's serialized retention owner. */
    private static JSONObject staOn() throws Exception {
        android.os.IBinder service = (android.os.IBinder)Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, "wifi");
        Object wifi = Class.forName("android.net.wifi.IWifiManager$Stub")
            .getMethod("asInterface", android.os.IBinder.class).invoke(null, service);
        Class<?> type = Class.forName("android.net.wifi.IWifiManager");
        int ap = ((Number)type.getMethod("getWifiApEnabledState").invoke(wifi)).intValue();
        if (ap != 11) throw new IllegalStateException("STA requires confirmed AP disabled");
        if (!Boolean.TRUE.equals(type.getMethod("setWifiEnabled", String.class, boolean.class)
                .invoke(wifi, "android", true))) throw new java.io.IOException("STA enable rejected");
        long end = android.os.SystemClock.elapsedRealtime() + 15000;
        while (android.os.SystemClock.elapsedRealtime() < end) {
            PioneerRootSessionHelper.checkTask();
            int state = ((Number)type.getMethod("getWifiEnabledState").invoke(wifi)).intValue();
            if (state == 3) return new JSONObject().put("staEnabled", true);
            Thread.sleep(50);
        }
        throw new java.io.IOException("STA enable completion not confirmed");
    }

    private static JSONObject staOff() throws Exception {
        String before = shell("settings get global wifi_on; settings get global wifi_saved_state", 10_000);
        android.os.IBinder service = (android.os.IBinder)Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, "wifi");
        Object wifi = Class.forName("android.net.wifi.IWifiManager$Stub")
            .getMethod("asInterface", android.os.IBinder.class).invoke(null, service);
        Object accepted = Class.forName("android.net.wifi.IWifiManager")
            .getMethod("setWifiEnabled", String.class, boolean.class).invoke(wifi, "android", false);
        if (!Boolean.TRUE.equals(accepted)) throw new java.io.IOException("STA disable rejected");
        shell("settings put global wifi_saved_state 0", 10_000);
        String after = shell("settings get global wifi_on; settings get global wifi_saved_state", 10_000);
        if (!after.trim().equals("0\n0")) throw new java.io.IOException("STA persistence not cleared: " + after);
        return new JSONObject().put("before", before.trim()).put("after", after.trim());
    }

    private static JSONObject wifiPolicy(String mode) throws Exception {
        Class<?> type = Class.forName("jp.pioneer.ceam.DataManager.DataManager");
        Object manager = type.getMethod("getInstance").invoke(null);
        String key = "7##2#1#FAL#P#T003#0000000039";
        java.lang.reflect.Method read = type.getMethod("GetDataInfo", String.class, byte[].class, Integer.class);
        byte[] value = new byte[1];
        // OEM GetDataInfo mutates its Integer size via JNI and rejects cached Integer.valueOf values.
        int rc = ((Number)read.invoke(manager, key, value, new Integer(1))).intValue();
        if (rc != 0) throw new java.io.IOException("OEM mode read failed rc=" + rc);
        int before = value[0] & 255;
        if (mode != null && !mode.isEmpty()) {
            if (!mode.matches("[012]")) throw new IllegalArgumentException("mode must be 0,1,2");
            value[0] = Byte.parseByte(mode);
            rc = ((Number)type.getMethod("SetDataInfo", String.class, byte[].class, int.class)
                .invoke(manager, key, value, 1)).intValue();
            if (rc != 0) throw new java.io.IOException("OEM mode write failed rc=" + rc);
            value[0] = -1;
            rc = ((Number)read.invoke(manager, key, value, new Integer(1))).intValue();
            if (rc != 0 || (value[0] & 255) != Integer.parseInt(mode))
                throw new java.io.IOException("OEM mode readback failed");
        }
        return new JSONObject().put("before", before).put("mode", value[0] & 255);
    }

    private static void requireCommand(String command) {
        if (command == null || command.length() > 2048) throw new IllegalArgumentException("command too long");
    }

    private static String shell(String command, long timeoutMillis) throws Exception {
        return commandOutput(new String[]{"/system/bin/sh", "-c", command}, timeoutMillis);
    }

    private static String commandOutput(String[] command, long timeoutMillis) throws Exception {
        return commandOutput(command, timeoutMillis, MAX_OUTPUT);
    }

    private static String commandOutput(String[] command, long timeoutMillis, int outputLimit) throws Exception {
        Process process = new ProcessBuilder(command)
            .redirectErrorStream(true).start();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            byte[] chunk = new byte[4096];
            try (InputStream input = process.getInputStream()) {
                int read;
                while ((read = input.read(chunk)) > 0) {
                    synchronized (buffer) {
                        if (buffer.size() < outputLimit) buffer.write(chunk, 0, Math.min(read, outputLimit - buffer.size()));
                    }
                }
            } catch (Exception ignored) {
            }
        }, "pioneer-probe-shell-reader");
        reader.start();
        // API 25 兼容：无 waitFor(timeout)/isAlive/destroyForcibly，用 exitValue 轮询。
        long deadline = android.os.SystemClock.elapsedRealtime() + timeoutMillis;
        try {
            while (true) {
                PioneerRootSessionHelper.checkTask();
                try {
                    process.exitValue();
                    break;
                } catch (IllegalThreadStateException running) {
                    if (android.os.SystemClock.elapsedRealtime() > deadline)
                        throw new java.io.IOException("shell timeout: " + command);
                    Thread.sleep(50);
                }
            }
            reader.join(500);
            synchronized (buffer) {
                return buffer.toString("UTF-8");
            }
        } finally {
            process.destroy();
            try { process.getInputStream().close(); } catch (Exception ignored) { }
            reader.interrupt();
            try { reader.join(500); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }
}
