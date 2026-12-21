package pl.capchem.workmate.skaner;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** Test sieci na terminalu: jaki DNS, co zwraca dla nazwy WorkMate, czy Technitium odpowiada, czy port 1111 jest osiągalny. */
public final class NetCheck {
    private NetCheck() {}

    static final String HOST = "workmate.capchem.com.pl";
    static final String TECHNITIUM = "192.168.219.27";
    static final String SERVER = "192.168.219.23";

    public static void run(Context c) {
        StringBuilder b = new StringBuilder("=== TEST SIECI ===\n");
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            LinkProperties lp = n != null ? cm.getLinkProperties(n) : null;
            NetworkCapabilities nc = n != null ? cm.getNetworkCapabilities(n) : null;
            b.append("Sieć: ").append(nc == null ? "brak" : nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" : nc.toString()).append('\n');
            if (lp != null) {
                b.append("Adresy terminala: ").append(lp.getLinkAddresses()).append('\n');
                b.append("Brama/trasy: ").append(lp.getRoutes()).append('\n');
                b.append("DNS z Wi-Fi (DHCP/IPv6): ").append(lp.getDnsServers()).append('\n');
                b.append("Prywatny DNS aktywny: ").append(lp.isPrivateDnsActive())
                        .append(lp.getPrivateDnsServerName() != null ? " → " + lp.getPrivateDnsServerName() : "").append('\n');
                b.append("Domeny wyszukiwania: ").append(lp.getDomains()).append('\n');
            }
            b.append("Ustawienie Prywatny DNS: ").append(Settings.Global.getString(c.getContentResolver(), "private_dns_mode"))
                    .append(" / ").append(Settings.Global.getString(c.getContentResolver(), "private_dns_specifier")).append('\n');
        } catch (Exception e) { b.append("info o sieci: ").append(e).append('\n'); }

        // 1) systemowy DNS (tak jak Chrome bez „bezpiecznego DNS”)
        b.append("\n1) System: ").append(HOST).append(" → ");
        try {
            InetAddress[] all = InetAddress.getAllByName(HOST);
            List<String> s = new ArrayList<>();
            for (InetAddress a : all) s.add(a.getHostAddress());
            b.append(s).append('\n');
        } catch (Exception e) { b.append("BŁĄD: ").append(e.getMessage()).append('\n'); }

        // 2) bezpośrednio do Technitium (UDP 53)
        b.append("2) Technitium ").append(TECHNITIUM).append(": ").append(HOST).append(" → ").append(queryA(TECHNITIUM, HOST)).append('\n');
        // 3) dla porównania publiczny DNS
        b.append("3) Google 8.8.8.8: ").append(HOST).append(" → ").append(queryA("8.8.8.8", HOST)).append('\n');

        // 4) połączenie z WorkMate
        b.append("4) TCP ").append(SERVER).append(":1111 → ").append(tcp(SERVER, 1111)).append('\n');
        try {
            InetAddress a = InetAddress.getByName(HOST);
            b.append("5) TCP ").append(HOST).append(":1111 (").append(a.getHostAddress()).append(") → ").append(tcp(a.getHostAddress(), 1111)).append('\n');
        } catch (Exception e) { b.append("5) TCP po nazwie: nie rozwiązano nazwy\n"); }
        b.append("=== koniec ===");
        ScanLog.add(b.toString());
    }

    static String tcp(String ip, int port) {
        long t = System.currentTimeMillis();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, port), 3000);
            return "OK (" + (System.currentTimeMillis() - t) + " ms)";
        } catch (Exception e) { return "BŁĄD: " + e.getClass().getSimpleName() + " " + e.getMessage(); }
    }

    /** Proste zapytanie DNS typu A przez UDP — zwraca listę adresów albo opis błędu/kodu odpowiedzi. */
    static String queryA(String server, String name) {
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setSoTimeout(2500);
            ByteArrayOutputStream q = new ByteArrayOutputStream();
            q.write(new byte[]{0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00});
            for (String part : name.split("\\.")) { q.write(part.length()); q.write(part.getBytes("US-ASCII")); }
            q.write(new byte[]{0x00, 0x00, 0x01, 0x00, 0x01});
            byte[] req = q.toByteArray();
            sock.send(new DatagramPacket(req, req.length, InetAddress.getByName(server), 53));
            byte[] buf = new byte[1500];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            sock.receive(resp);
            int rcode = buf[3] & 0x0F, an = ((buf[6] & 0xFF) << 8) | (buf[7] & 0xFF);
            if (rcode != 0) return "odpowiedź z błędem, kod " + rcode + (rcode == 3 ? " (NXDOMAIN — nie zna tej nazwy)" : rcode == 5 ? " (REFUSED — odmówił)" : "");
            int p = 12;
            while (buf[p] != 0) p += (buf[p] & 0xFF) + 1;          // pytanie: nazwa
            p += 5;                                                   // 0 + typ + klasa
            List<String> ips = new ArrayList<>();
            for (int i = 0; i < an && p < resp.getLength(); i++) {
                if ((buf[p] & 0xC0) == 0xC0) p += 2; else { while (buf[p] != 0) p += (buf[p] & 0xFF) + 1; p++; }
                int type = ((buf[p] & 0xFF) << 8) | (buf[p + 1] & 0xFF);
                int len = ((buf[p + 8] & 0xFF) << 8) | (buf[p + 9] & 0xFF);
                p += 10;
                if (type == 1 && len == 4) ips.add((buf[p] & 0xFF) + "." + (buf[p + 1] & 0xFF) + "." + (buf[p + 2] & 0xFF) + "." + (buf[p + 3] & 0xFF));
                else if (type == 5) ips.add("CNAME");
                p += len;
            }
            return ips.isEmpty() ? "brak adresu w odpowiedzi" : ips.toString();
        } catch (java.net.SocketTimeoutException e) {
            return "BRAK ODPOWIEDZI (2,5 s) — serwer DNS nieosiągalny z tej sieci albo blokuje";
        } catch (Exception e) {
            return "BŁĄD: " + e.getClass().getSimpleName() + " " + e.getMessage();
        }
    }
}
