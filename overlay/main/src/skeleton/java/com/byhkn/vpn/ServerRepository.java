package com.byhkn.vpn;

import android.content.Context;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Downloads and parses the free public VPN Gate server list. */
public class ServerRepository {

    private static final String[] SOURCES = {
            // GitHub mirror (updated by the repo every 2 hours) - works on mobile data too
            "https://raw.githubusercontent.com/hknkaradogan-cpu/By-Hkn-VPN-/servers/servers.csv",
            "https://cdn.jsdelivr.net/gh/hknkaradogan-cpu/By-Hkn-VPN-@servers/servers.csv",
            "https://www.vpngate.net/api/iphone/",
            "http://www.vpngate.net/api/iphone/",
    };
    private static final String CACHE = "servers.csv";

    /** Returns servers grouped by country, best (highest score) first in each group. */
    public static Map<String, List<Server>> load(Context ctx, boolean forceNetwork) throws Exception {
        String csv = null;
        Exception last = null;
        File cache = new File(ctx.getFilesDir(), CACHE);
        boolean cacheFresh = cache.exists() && System.currentTimeMillis() - cache.lastModified() < 30 * 60 * 1000;

        if (!forceNetwork && cacheFresh)
            csv = readFile(cache);

        if (csv == null) {
            for (String src : SOURCES) {
                try {
                    csv = download(src);
                    if (csv != null && csv.contains("OpenVPN_ConfigData_Base64")) {
                        try (FileOutputStream fo = new FileOutputStream(cache)) {
                            fo.write(csv.getBytes(StandardCharsets.UTF_8));
                        }
                        break;
                    }
                    csv = null;
                } catch (Exception e) {
                    last = e;
                }
            }
        }
        if (csv == null && cache.exists())
            csv = readFile(cache);   // offline fallback: last good list
        if (csv == null)
            throw last != null ? last : new Exception("Sunucu listesi alınamadı");

        return parse(csv);
    }

    static Map<String, List<Server>> parse(String csv) throws Exception {
        TreeMap<String, List<Server>> byCountry = new TreeMap<>();
        BufferedReader br = new BufferedReader(new StringReader(csv));
        String line;
        while ((line = br.readLine()) != null) {
            if (line.startsWith("*") || line.startsWith("#") || line.trim().isEmpty())
                continue;
            String[] f = line.split(",");
            if (f.length < 15)
                continue;
            try {
                Server s = new Server();
                s.host = f[0];
                s.ip = f[1];
                s.score = parseLong(f[2]);
                s.ping = (int) parseLong(f[3]);
                s.speed = parseLong(f[4]);
                s.country = f[5];
                s.countryCode = f[6];
                s.configBase64 = f[14];
                if (s.configBase64.length() < 100 || s.country.isEmpty())
                    continue;
                try {
                    String cfg = new String(android.util.Base64.decode(s.configBase64, android.util.Base64.DEFAULT), StandardCharsets.UTF_8);
                    s.tcp = cfg.contains("\nproto tcp");
                } catch (Exception ignored) {
                }
                s.country = turkishName(s.countryCode, s.country);
                byCountry.computeIfAbsent(s.country, k -> new ArrayList<>()).add(s);
            } catch (Exception ignored) {
            }
        }
        LinkedHashMap<String, List<Server>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<Server>> e : byCountry.entrySet()) {
            List<Server> l = e.getValue();
            Collections.sort(l, (a, b) -> a.tcp != b.tcp ? (a.tcp ? -1 : 1) : Long.compare(b.score, a.score));
            out.put(e.getKey(), l);
        }
        return out;
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String download(String src) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(src).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "By-Hkn-VPN/1.0");
        try (InputStream in = c.getInputStream()) {
            return readStream(in);
        } finally {
            c.disconnect();
        }
    }

    private static String readFile(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return readStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static String readStream(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0)
            bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }

    static String turkishName(String cc, String fallback) {
        try {
            String n = new java.util.Locale("", cc).getDisplayCountry(new java.util.Locale("tr"));
            if (n != null && !n.isEmpty() && !n.equalsIgnoreCase(cc)) return n;
        } catch (Exception ignored) {
        }
        return fallback;
    }

    /** Signal level 1..4 from speed and ping. */
    public static int signal(Server s) {
        long mbps = s.speed / 1_000_000;
        int lv = mbps > 100 ? 4 : mbps > 40 ? 3 : mbps > 10 ? 2 : 1;
        if (s.ping > 150 && lv > 1) lv--;
        return lv;
    }

    /** Country code (e.g. "JP") to flag emoji. */
    public static String flag(String cc) {
        if (cc == null || cc.length() != 2)
            return "🌐";
        int a = Character.codePointAt(cc.toUpperCase(), 0) - 'A' + 0x1F1E6;
        int b = Character.codePointAt(cc.toUpperCase(), 1) - 'A' + 0x1F1E6;
        return new String(Character.toChars(a)) + new String(Character.toChars(b));
    }
}
