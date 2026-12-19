package com.byhkn.vpn;

/** One free VPN Gate server. */
public class Server {
    public String host;
    public String ip;
    public long score;
    public int ping;
    public long speed;       // bits per second
    public String country;
    public String countryCode;
    public String configBase64;
    public boolean tcp;

    public String label() {
        return ip + "  •  " + (speed / 1_000_000) + " Mbps  •  " + ping + " ms";
    }
}
