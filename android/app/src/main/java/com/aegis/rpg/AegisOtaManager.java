package com.aegis.rpg;

import android.content.Context;
import android.content.pm.PackageInfo;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class AegisOtaManager {

    public static class OtaResult {
        public final boolean ok;
        public final String version;
        public final String notes;
        public final String error;

        public OtaResult(boolean ok, String version, String notes, String error) {
            this.ok = ok;
            this.version = version;
            this.notes = notes;
            this.error = error;
        }
    }

    public static File getOtaDir(Context context) {
        return new File(context.getFilesDir(), "ota");
    }

    public static String getInstalledApkVersion(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                return pi.versionName;
            }
        } catch (Exception ignored) {
        }
        return "4.0.0";
    }

    public static int getMajor(String version) {
        if (version == null) return 0;
        String clean = version.replaceFirst("^[vV]", "").trim();
        String[] parts = clean.split("\\.");
        return parsePart(parts, 0);
    }

    public static int compareSemver(String a, String b) {
        String[] pa = (a == null ? "0" : a.replaceFirst("^[vV]", "").trim()).split("\\.");
        String[] pb = (b == null ? "0" : b.replaceFirst("^[vV]", "").trim()).split("\\.");
        for (int i = 0; i < 3; i++) {
            int na = parsePart(pa, i);
            int nb = parsePart(pb, i);
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private static int parsePart(String[] parts, int idx) {
        if (idx >= parts.length) return 0;
        String digits = parts[idx].replaceAll("[^0-9].*$", "");
        if (digits.isEmpty()) return 0;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static synchronized JSONObject readMeta(Context context) {
        try {
            File metaFile = new File(getOtaDir(context), "meta.json");
            if (!metaFile.exists()) return null;
            byte[] data = readFileBytes(metaFile);
            return new JSONObject(new String(data, StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static synchronized void writeMeta(Context context, JSONObject meta) {
        try {
            File dir = getOtaDir(context);
            if (!dir.exists()) dir.mkdirs();
            File tmp = new File(dir, "meta.json.tmp");
            File dest = new File(dir, "meta.json");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(meta.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            if (dest.exists()) dest.delete();
            tmp.renameTo(dest);
        } catch (Exception ignored) {
        }
    }

    public static synchronized void clearOta(Context context) {
        try {
            File dir = getOtaDir(context);
            if (dir.exists()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) f.delete();
                }
                dir.delete();
            }
        } catch (Exception ignored) {
        }
    }

    public static synchronized String getEffectiveVersion(Context context) {
        String apkVer = getInstalledApkVersion(context);
        JSONObject meta = readMeta(context);
        File htmlFile = new File(getOtaDir(context), "index.html");
        if (meta != null && htmlFile.exists()) {
            String otaVer = meta.optString("version", "");
            if (!otaVer.isEmpty() && getMajor(otaVer) == getMajor(apkVer) && compareSemver(otaVer, apkVer) > 0) {
                return otaVer;
            }
        }
        return apkVer;
    }

    public static synchronized File resolveActiveOtaHtml(Context context) {
        String apkVer = getInstalledApkVersion(context);
        JSONObject meta = readMeta(context);
        File htmlFile = new File(getOtaDir(context), "index.html");
        if (meta == null || !htmlFile.exists()) return null;

        String otaVer = meta.optString("version", "");
        if (otaVer.isEmpty() || getMajor(otaVer) != getMajor(apkVer) || compareSemver(otaVer, apkVer) <= 0) {
            clearOta(context);
            return null;
        }

        int attempts = meta.optInt("bootAttempts", 0);
        if (attempts >= 2) {
            // Auto-rollback se o pacote OTA falhar 2 vezes seguidas ao inicializar
            clearOta(context);
            return null;
        }

        try {
            meta.put("bootAttempts", attempts + 1);
            writeMeta(context, meta);
        } catch (Exception ignored) {
        }
        return htmlFile;
    }

    public static synchronized void confirmOtaHealthy(Context context, String runningVersion) {
        JSONObject meta = readMeta(context);
        if (meta == null) return;
        String otaVer = meta.optString("version", "");
        if (runningVersion == null || runningVersion.isEmpty() || runningVersion.equals(otaVer)) {
            try {
                meta.put("bootAttempts", 0);
                writeMeta(context, meta);
            } catch (Exception ignored) {
            }
        }
    }

    public static OtaResult downloadAndInstallOta(Context context, String manifestUrl, String expectedVersion) {
        try {
            String apkVer = getInstalledApkVersion(context);
            byte[] manifestBytes = fetchBytesWithRedirects(manifestUrl, apkVer);
            JSONObject manifest = new JSONObject(new String(manifestBytes, StandardCharsets.UTF_8));
            String ver = manifest.optString("version", "").replaceFirst("^[vV]", "").trim();
            String expectedSha = manifest.optString("sha256", "").trim().toLowerCase();
            String htmlUrl = manifest.optString("url", "").trim();
            String notes = manifest.optString("notes", "").trim();

            if (ver.isEmpty() || htmlUrl.isEmpty() || !expectedSha.matches("^[0-9a-f]{64}$")) {
                return new OtaResult(false, "", "", "Manifesto OTA inválido.");
            }
            if (expectedVersion != null && !expectedVersion.isEmpty()) {
                String expClean = expectedVersion.replaceFirst("^[vV]", "").trim();
                if (!ver.equals(expClean)) {
                    return new OtaResult(false, "", "", "Versão do manifesto OTA divergente.");
                }
            }
            if (getMajor(ver) != getMajor(apkVer)) {
                return new OtaResult(false, "", "", "Atualização estrutural requer novo APK.");
            }
            if (compareSemver(ver, getEffectiveVersion(context)) <= 0) {
                return new OtaResult(false, ver, notes, "Versão já instalada.");
            }

            byte[] htmlBytes = fetchBytesWithRedirects(htmlUrl, apkVer);
            String actualSha = sha256Hex(htmlBytes);
            if (!actualSha.equals(expectedSha)) {
                return new OtaResult(false, "", "", "Falha na integridade SHA-256.");
            }
            int headLen = Math.min(htmlBytes.length, 400);
            String preview = new String(htmlBytes, 0, headLen, StandardCharsets.UTF_8).toLowerCase();
            if (!preview.contains("<!doctype html") || htmlBytes.length < 20000) {
                return new OtaResult(false, "", "", "HTML OTA inválido.");
            }

            synchronized (AegisOtaManager.class) {
                File dir = getOtaDir(context);
                if (!dir.exists()) dir.mkdirs();
                File tmp = new File(dir, "index.html.tmp");
                File dest = new File(dir, "index.html");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(htmlBytes);
                    fos.flush();
                }
                if (dest.exists()) dest.delete();
                if (!tmp.renameTo(dest)) {
                    return new OtaResult(false, "", "", "Erro ao salvar arquivo OTA.");
                }
                JSONObject meta = new JSONObject();
                meta.put("version", ver);
                meta.put("binaryVersion", apkVer);
                meta.put("sha256", actualSha);
                meta.put("notes", notes);
                meta.put("bootAttempts", 0);
                meta.put("installedAt", System.currentTimeMillis());
                writeMeta(context, meta);
            }
            return new OtaResult(true, ver, notes, null);
        } catch (Exception e) {
            return new OtaResult(false, "", "", e.getMessage() != null ? e.getMessage() : "Erro no OTA.");
        }
    }

    private static byte[] fetchBytesWithRedirects(String urlStr, String apkVer) throws Exception {
        if (urlStr == null || !urlStr.startsWith("https://")) {
            throw new Exception("URL OTA inválida (precisa ser HTTPS).");
        }
        String current = urlStr;
        HttpURLConnection conn = null;
        try {
            for (int r = 0; r < 8; r++) {
                URL u = new URL(current);
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "AegisSystem-Android-OTA/" + apkVer);
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null) throw new Exception("Redirecionamento OTA inválido.");
                    current = new URL(u, loc).toString();
                    continue;
                }
                if (code != 200) {
                    throw new Exception("HTTP " + code);
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int total = 0;
                try (InputStream in = conn.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > 12 * 1024 * 1024) throw new Exception("OTA excede limite de tamanho.");
                        bos.write(buf, 0, n);
                    }
                }
                return bos.toByteArray();
            }
            throw new Exception("Muitos redirecionamentos no OTA.");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] readFileBytes(File file) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try (FileInputStream fis = new FileInputStream(file)) {
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : digest) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}
