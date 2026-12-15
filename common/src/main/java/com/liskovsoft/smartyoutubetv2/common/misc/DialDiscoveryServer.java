package com.liskovsoft.smartyoutubetv2.common.misc;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.system.Os;
import android.system.OsConstants;
import com.liskovsoft.sharedutils.helpers.AppInfoHelpers;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers.RemoteController;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.RemoteControlData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.lounge.LoungeService;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Local Wi-Fi / Ethernet SSDP + DIAL Discovery Server (Official YouTube TV / Cobalt compatible).
 * Supports smooth pairing while in foreground AND app wake/launch via POST /apps/YouTube when in background.
 */
public class DialDiscoveryServer {
    private static final String TAG = "DialDiscoveryServer";
    private static final String SSDP_ADDRESS = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final int PREFERRED_HTTP_PORT = 56789;
    private static final String DIAL_ST = "urn:dial-multiscreen-org:service:dial:1";
    private static final String APP_PATH = "/apps/YouTube";
    private static final String MUSIC_APP_PATH = "/apps/YouTubeMusic";
    private final AtomicLong mLastSearchLogMs = new AtomicLong(0);

    @SuppressLint("StaticFieldLeak")
    private static DialDiscoveryServer sInstance;
    private final Context mContext;
    private final String mDeviceUuid;
    private final String mPassiveSessionId = UUID.randomUUID().toString();
    private volatile boolean mRunning;
    private ServerSocket mHttpServer;
    private MulticastSocket mWildcardSocket;
    private FileDescriptor mNativeExactFd;
    private FileDescriptor mNativeWildcardFd;
    private DatagramSocket mSendSocket;
    private WifiManager.MulticastLock mMulticastLock;
    private volatile int mHttpPort = -1;
    private final AtomicLong mLastReplyTimeMs = new AtomicLong(0);
    private volatile String mLastReplyClient = "";
    private final ExecutorService mHttpPool = new ThreadPoolExecutor(
            0, 8, 30L, TimeUnit.SECONDS,
            new SynchronousQueue<>(),
            r -> {
                Thread t = new Thread(r, "SmartTube-DIAL-Worker");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.DiscardPolicy()
    );

    private DialDiscoveryServer(Context context) {
        mContext = context.getApplicationContext();
        try {
            System.setProperty("java.net.preferIPv4Stack", "true");
        } catch (Throwable ignored) {}
        mDeviceUuid = UUID.nameUUIDFromBytes(
                ("SmartTubeReborn-" + Helpers.getUserDeviceName(mContext)).getBytes(StandardCharsets.UTF_8)
        ).toString();
    }

    public static synchronized DialDiscoveryServer instance(Context context) {
        if (sInstance == null) {
            sInstance = new DialDiscoveryServer(context);
        }
        return sInstance;
    }

    private String getActiveDeviceUuid() {
        try {
            String loungeDeviceId = LoungeService.instance().getDeviceId();
            if (loungeDeviceId != null && !loungeDeviceId.isEmpty()) {
                return loungeDeviceId;
            }
        } catch (Throwable ignored) {}
        return mDeviceUuid;
    }

    /**
     * Like official YouTube TV (Cobalt): "running" while the app is in the foreground, "stopped" otherwise.
     * When "stopped", phones still see the TV in the Cast menu and send POST /apps/YouTube to wake/launch it.
     */
    private static volatile boolean sAppVisible = false;

    public static boolean isAppVisible() {
        return sAppVisible;
    }

    public static void setAppVisible(boolean visible) {
        if (sAppVisible == visible) {
            return;
        }
        boolean becameVisible = visible && !sAppVisible;
        sAppVisible = visible;
        android.util.Log.i(TAG, "DIAL app state -> " + (visible ? "running" : "stopped"));
        if (becameVisible && sInstance != null) {
            sInstance.sendSsdpNotifyBurst();
        }
    }

    public static void notifyPlaybackActive() {
        if (sAppVisible && sInstance != null) {
            sInstance.sendSsdpNotifyBurst();
        }
    }

    public synchronized void start() {
        if (mRunning) {
            return;
        }
        mRunning = true;
        // Use Helpers.isAppInForeground() (not isAppInForegroundFixed which returns false while SplashPresenter is active!)
        sAppVisible = Helpers.isAppInForeground();
        android.util.Log.i(TAG, "Starting DialDiscoveryServer (UUID=" + getActiveDeviceUuid() + ", visible=" + sAppVisible + ")");

        // Ensure Lounge remote control listener is enabled so <screenId>, <yumi>, <oisi> are ready
        try {
            LoungeService.instance().setOnIdentityUpdatedListener(this::sendSsdpNotifyBurst);
            RemoteControlData.instance(mContext).enableDeviceLink(true);
            PlaybackPresenter.instance(mContext);
        } catch (Throwable ignored) {}

        acquireMulticastLock();
        startHttpServerThread();
        startSsdpResponderThreads();
        startSsdpNotifyThread();
    }

    public synchronized void stop() {
        mRunning = false;
        if (Build.VERSION.SDK_INT >= 21) {
            closeNativeFd(mNativeExactFd);
            mNativeExactFd = null;
            closeNativeFd(mNativeWildcardFd);
            mNativeWildcardFd = null;
        }
        try {
            if (mWildcardSocket != null) {
                mWildcardSocket.close();
                mWildcardSocket = null;
            }
        } catch (Exception ignored) {}
        try {
            if (mSendSocket != null) {
                mSendSocket.close();
                mSendSocket = null;
            }
        } catch (Exception ignored) {}
        try {
            if (mHttpServer != null) {
                mHttpServer.close();
                mHttpServer = null;
            }
        } catch (Exception ignored) {}
        releaseMulticastLock();
    }

    @TargetApi(21)
    private void closeNativeFd(FileDescriptor fd) {
        if (fd != null && fd.valid()) {
            try {
                Os.close(fd);
            } catch (Throwable ignored) {}
        }
    }

    public boolean isRunning() {
        return mRunning;
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wifi = (WifiManager) mContext.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                if (mMulticastLock == null) {
                    mMulticastLock = wifi.createMulticastLock("smarttube_reborn_dial_lock");
                    mMulticastLock.setReferenceCounted(false);
                }
                if (!mMulticastLock.isHeld()) {
                    mMulticastLock.acquire();
                }
            }
        } catch (Throwable e) {
            android.util.Log.w(TAG, "MulticastLock acquire skipped: " + e.getMessage());
        }
    }

    private void releaseMulticastLock() {
        try {
            if (mMulticastLock != null && mMulticastLock.isHeld()) {
                mMulticastLock.release();
            }
        } catch (Throwable ignored) {}
    }

    private void startHttpServerThread() {
        Thread httpThread = new Thread(() -> {
            try {
                try {
                    mHttpServer = new ServerSocket();
                    mHttpServer.setReuseAddress(true);
                    mHttpServer.bind(new InetSocketAddress("0.0.0.0", PREFERRED_HTTP_PORT));
                } catch (Exception e) {
                    mHttpServer = new ServerSocket(0);
                }
                mHttpPort = mHttpServer.getLocalPort();
                android.util.Log.i(TAG, "DIAL HTTP Server listening on port " + mHttpPort + " (IP=" + getLocalIpAddress() + ")");

                while (mRunning && !mHttpServer.isClosed()) {
                    try {
                        Socket client = mHttpServer.accept();
                        mHttpPool.execute(() -> handleHttpClientSync(client));
                    } catch (Exception e) {
                        if (mRunning) {
                            android.util.Log.w(TAG, "DIAL HTTP client error: " + e.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                android.util.Log.e(TAG, "DIAL HTTP Server failed: " + e.getMessage());
            }
        }, "SmartTube-DIAL-HTTP");
        httpThread.setDaemon(true);
        httpThread.start();
    }

    private static boolean isAllowedOrigin(String origin) {
        if (origin == null || origin.isEmpty()) {
            return true; // Native Android / iOS YouTube & YouTube Music apps
        }
        String lower = origin.toLowerCase(Locale.ROOT).trim();
        return "https://www.youtube.com".equals(lower)
                || "https://music.youtube.com".equals(lower)
                || "https://m.youtube.com".equals(lower)
                || "https://tv.youtube.com".equals(lower)
                || "https://youtube.com".equals(lower)
                || lower.startsWith("package:")
                || lower.startsWith("chrome-extension://");
    }

    private static String corsHeaders(String originHeader, boolean includePreflight) {
        StringBuilder sb = new StringBuilder();
        if (originHeader == null || originHeader.isEmpty()) {
            sb.append("Access-Control-Allow-Origin: *\r\n");
        } else {
            sb.append("Access-Control-Allow-Origin: ").append(originHeader).append("\r\n");
            sb.append("Vary: Origin\r\n");
        }
        if (includePreflight) {
            sb.append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n");
            sb.append("Access-Control-Allow-Headers: Content-Type\r\n");
            sb.append("Access-Control-Allow-Private-Network: true\r\n");
        }
        return sb.toString();
    }

    private static String readHeaderLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        boolean sawByte = false;
        while ((b = in.read()) != -1) {
            sawByte = true;
            if (b == '\n') {
                break;
            }
            if (b != '\r' && buf.size() < 8192) {
                buf.write(b);
            }
        }
        if (!sawByte && buf.size() == 0) {
            return null;
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private void handleHttpClientSync(Socket client) {
        try {
            client.setSoTimeout(5000);
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            String requestLine = readHeaderLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }

            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String path = parts.length > 1 ? parts[1] : "/";

            int contentLength = 0;
            String originHeader = null;
            int headerCount = 0;
            String line;
            while (headerCount++ < 64 && (line = readHeaderLine(in)) != null && !line.isEmpty()) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("content-length:")) {
                    try {
                        contentLength = Integer.parseInt(line.substring(15).trim());
                    } catch (NumberFormatException ignored) {}
                } else if (lower.startsWith("origin:")) {
                    originHeader = line.substring(7).trim();
                }
            }

            OutputStream out = client.getOutputStream();

            if (!isAllowedOrigin(originHeader)) {
                android.util.Log.w(TAG, "Rejected DIAL request from untrusted Origin: " + originHeader);
                byte[] forbidden = "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .getBytes(StandardCharsets.UTF_8);
                out.write(forbidden);
                out.flush();
                return;
            }

            String postBody = "";
            if (contentLength > 0 && contentLength <= 8192) {
                byte[] bodyBytes = new byte[contentLength];
                int totalRead = 0;
                while (totalRead < contentLength) {
                    int read = in.read(bodyBytes, totalRead, contentLength - totalRead);
                    if (read <= 0) {
                        break;
                    }
                    totalRead += read;
                }
                if (totalRead > 0) {
                    postBody = new String(bodyBytes, 0, totalRead, StandardCharsets.UTF_8);
                }
            }

            String localIp = getLocalIpAddress();
            if (localIp == null) {
                localIp = "127.0.0.1";
            }

            if ("OPTIONS".equalsIgnoreCase(method)) {
                String headers = "HTTP/1.1 204 No Content\r\n"
                        + corsHeaders(originHeader, true)
                        + "Content-Length: 0\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(headers.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } else if (path.startsWith("/dd.xml")) {
                String clientIp = client.getInetAddress() != null ? client.getInetAddress().getHostAddress() : "?";
                android.util.Log.i(TAG, "DIAL GET /dd.xml from " + clientIp);
                String friendlyName = String.format("%s (%s)",
                        Helpers.getUserDeviceName(mContext),
                        AppInfoHelpers.getAppLabel(mContext));
                String activeUuid = getActiveDeviceUuid();
                String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n"
                        + "<root xmlns=\"urn:schemas-upnp-org:device-1-0\" xmlns:r=\"urn:restful-tv-org:schemas:upnp-dd\">\r\n"
                        + "  <specVersion><major>1</major><minor>0</minor></specVersion>\r\n"
                        + "  <URLBase>http://" + localIp + ":" + mHttpPort + "</URLBase>\r\n"
                        + "  <device>\r\n"
                        + "    <deviceType>urn:schemas-upnp-org:device:tvdevice:1</deviceType>\r\n"
                        + "    <friendlyName>" + escapeXml(friendlyName) + "</friendlyName>\r\n"
                        + "    <manufacturer>" + escapeXml(Build.MANUFACTURER != null ? Build.MANUFACTURER : "Google") + "</manufacturer>\r\n"
                        + "    <modelName>" + escapeXml(Build.MODEL != null ? Build.MODEL : "SmartTube Reborn TV") + "</modelName>\r\n"
                        + "    <UDN>uuid:" + escapeXml(activeUuid) + "</UDN>\r\n"
                        + "    <serviceList>\r\n"
                        + "      <service>\r\n"
                        + "        <serviceType>urn:dial-multiscreen-org:service:dial:1</serviceType>\r\n"
                        + "        <serviceId>urn:dial-multiscreen-org:serviceId:dial</serviceId>\r\n"
                        + "        <SCPDURL>/scpd.xml</SCPDURL>\r\n"
                        + "        <controlURL>/control</controlURL>\r\n"
                        + "        <eventSubURL>/events</eventSubURL>\r\n"
                        + "      </service>\r\n"
                        + "    </serviceList>\r\n"
                        + "  </device>\r\n"
                        + "</root>";
                byte[] payload = xml.getBytes(StandardCharsets.UTF_8);
                String headers = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: application/xml; charset=utf-8\r\n"
                        + "Content-Length: " + payload.length + "\r\n"
                        + "APPLICATION-URL: http://" + localIp + ":" + mHttpPort + "/apps/\r\n"
                        + corsHeaders(originHeader, false)
                        + "Connection: close\r\n\r\n";
                out.write(headers.getBytes(StandardCharsets.UTF_8));
                out.write(payload);
                out.flush();
            } else if (path.equals(APP_PATH) || path.startsWith(APP_PATH + "?") || path.startsWith(APP_PATH + "/")
                    || path.equals(MUSIC_APP_PATH) || path.startsWith(MUSIC_APP_PATH + "?") || path.startsWith(MUSIC_APP_PATH + "/")) {
                if ("POST".equalsIgnoreCase(method)) {
                    // Official YouTube TV (Cobalt) behavior: if the app was in background ("stopped"),
                    // POST /apps/YouTube wakes/launches it to the foreground and opens the Lounge session.
                    if (!sAppVisible) {
                        sAppVisible = true;
                        CountDownLatch wakeLatch = new CountDownLatch(1);
                        Utils.post(() -> {
                            try {
                                RemoteController rc = PlaybackPresenter.instance(mContext).getController(RemoteController.class);
                                if (rc != null) {
                                    rc.onDialLaunch();
                                } else {
                                    Utils.turnScreenOn(mContext);
                                    ViewManager.instance(mContext).moveAppToForeground();
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                wakeLatch.countDown();
                            }
                        });
                        try {
                            wakeLatch.await(500, TimeUnit.MILLISECONDS);
                        } catch (InterruptedException ignored) {}
                    }

                    String pairingCode = extractParam(postBody, "pairingCode");
                    if (pairingCode == null || pairingCode.isEmpty()) {
                        int qIdx = path.indexOf('?');
                        if (qIdx >= 0 && qIdx + 1 < path.length()) {
                            pairingCode = extractParam(path.substring(qIdx + 1), "pairingCode");
                        }
                    }
                    android.util.Log.i(TAG, "DIAL POST /apps/YouTube -> pairingCode=" + pairingCode);
                    if (pairingCode != null && !pairingCode.isEmpty()) {
                        LoungeService.instance().registerDialPairingCode(pairingCode);
                    }
                    String location = "http://" + localIp + ":" + mHttpPort + "/apps/YouTube/run";
                    String headers = "HTTP/1.1 201 Created\r\n"
                            + "Location: " + location + "\r\n"
                            + corsHeaders(originHeader, false)
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n";
                    out.write(headers.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } else if ("DELETE".equalsIgnoreCase(method)) {
                    String headers = "HTTP/1.1 200 OK\r\n"
                            + corsHeaders(originHeader, false)
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n";
                    out.write(headers.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } else {
                    LoungeService lounge = LoungeService.instance();
                    String screenId = lounge.getScreenId();
                    String yumi = lounge.getYumi();
                    String oisi = lounge.getOisi();
                    String oisiTimestamp = lounge.getOisiTimestamp();
                    String playerState = lounge.getDialPlayerState();
                    String deviceId = getActiveDeviceUuid();
                    String brand = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
                    String model = Build.MODEL != null ? Build.MODEL : "";

                    boolean appRunning = sAppVisible || Helpers.isAppInForeground();
                    if (appRunning && !sAppVisible) {
                        sAppVisible = true;
                    }
                    StringBuilder addSb = new StringBuilder();
                    if (appRunning && screenId != null && !screenId.isEmpty()) {
                        // Exact Cobalt / TizenTube YouTube TV <additionalData> format for seamless cold auto-connect
                        addSb.append("  <additionalData>\r\n");
                        if (yumi != null && yumi.length() <= 128) {
                            addSb.append("    <yumi>").append(escapeXml(yumi)).append("</yumi>\r\n");
                        }
                        addSb.append("    <screenId>").append(escapeXml(screenId)).append("</screenId>\r\n");
                        addSb.append("    <testYWRkaXR>c0ef1ca</testYWRkaXR>\r\n");
                        if (oisiTimestamp != null && !oisiTimestamp.isEmpty()) {
                            String oisiVal = (oisi != null && !oisi.isEmpty()) ? oisi : "null";
                            addSb.append("    <oisi>").append(escapeXml(oisiVal)).append("</oisi>\r\n");
                            addSb.append("    <oisiTimestamp>").append(escapeXml(oisiTimestamp)).append("</oisiTimestamp>\r\n");
                        }
                        addSb.append("    <passiveSessionId>").append(escapeXml(mPassiveSessionId)).append("</passiveSessionId>\r\n");
                        if (playerState != null && !playerState.isEmpty()) {
                            addSb.append("    <playerState>").append(escapeXml(playerState)).append("</playerState>\r\n");
                        }
                        addSb.append("    <model>").append(escapeXml(model)).append("</model>\r\n");
                        addSb.append("    <theme>cl</theme>\r\n");
                        addSb.append("    <brand>").append(escapeXml(brand)).append("</brand>\r\n");
                        if (deviceId != null && !deviceId.isEmpty()) {
                            addSb.append("    <deviceId>").append(escapeXml(deviceId)).append("</deviceId>\r\n");
                        }
                        addSb.append("  </additionalData>\r\n");
                    }

                    String clientIp = client.getInetAddress() != null ? client.getInetAddress().getHostAddress() : "?";
                    android.util.Log.i(TAG, "DIAL GET " + path + " from " + clientIp
                            + " -> state=" + (appRunning ? "running" : "stopped")
                            + ", hasScreenId=" + (screenId != null && !screenId.isEmpty())
                            + ", hasYumi=" + (yumi != null && !yumi.isEmpty())
                            + ", hasOisi=" + (oisi != null && !oisi.isEmpty() && !"null".equals(oisi))
                            + ", playerState=" + playerState);

                    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n"
                            + "<service xmlns=\"urn:dial-multiscreen-org:schemas:dial\" dialVer=\"1.7\">\r\n"
                            + "  <name>YouTube</name>\r\n"
                            + "  <options allowStop=\"true\"/>\r\n"
                            + "  <state>" + (appRunning ? "running" : "stopped") + "</state>\r\n"
                            + addSb.toString()
                            + "</service>";
                    byte[] payload = xml.getBytes(StandardCharsets.UTF_8);
                    String headers = "HTTP/1.1 200 OK\r\n"
                            + "Content-Type: application/xml; charset=utf-8\r\n"
                            + "Content-Length: " + payload.length + "\r\n"
                            + "APPLICATION-URL: http://" + localIp + ":" + mHttpPort + "/apps/\r\n"
                            + corsHeaders(originHeader, false)
                            + "Connection: close\r\n\r\n";
                    out.write(headers.getBytes(StandardCharsets.UTF_8));
                    out.write(payload);
                    out.flush();
                }
            } else {
                String clientIp = client.getInetAddress() != null ? client.getInetAddress().getHostAddress() : "?";
                android.util.Log.i(TAG, "DIAL 404 " + method + " " + path + " from " + clientIp);
                String headers = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                out.write(headers.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "HTTP handler error: " + e.getMessage());
        } finally {
            try {
                client.close();
            } catch (Exception ignored) {}
        }
    }

    private void startSsdpResponderThreads() {
        Thread wildcardThread = new Thread(() -> {
            try {
                if (mSendSocket == null || mSendSocket.isClosed()) {
                    mSendSocket = new DatagramSocket();
                }

                InetAddress group = InetAddress.getByName(SSDP_ADDRESS);
                InetAddress wildcardIPv4 = InetAddress.getByName("0.0.0.0");

                mWildcardSocket = new MulticastSocket(null);
                mWildcardSocket.setReuseAddress(true);
                mWildcardSocket.bind(new InetSocketAddress(wildcardIPv4, SSDP_PORT));
                try {
                    mWildcardSocket.setTimeToLive(4);
                    NetworkInterface activeNif = getActiveNetworkInterface();
                    if (activeNif != null) {
                        mWildcardSocket.setNetworkInterface(activeNif);
                    }
                } catch (Throwable ignored) {}

                boolean joined = joinAllIpv4MulticastInterfaces(mWildcardSocket, group);
                if (!joined) {
                    try {
                        mWildcardSocket.joinGroup(group);
                        joined = true;
                    } catch (Throwable ignored) {}
                }
                android.util.Log.i(TAG, "Java MulticastSocket listening on 0.0.0.0:1900 (joined=" + joined + ")");
                listenSsdpLoop(mWildcardSocket);
            } catch (Exception e) {
                android.util.Log.w(TAG, "Java MulticastSocket failed (" + e.getMessage() + "), falling back to native AF_INET");
                startNativeIpv4SsdpFallback();
            }
        }, "SmartTube-SSDP-Wildcard");
        wildcardThread.setDaemon(true);
        wildcardThread.start();
    }

    private boolean joinAllIpv4MulticastInterfaces(MulticastSocket socket, InetAddress group) {
        boolean joinedAny = false;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || !nif.supportsMulticast()) {
                    continue;
                }
                boolean hasIpv4 = false;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        hasIpv4 = true;
                        break;
                    }
                }
                if (hasIpv4) {
                    try {
                        socket.joinGroup(new InetSocketAddress(group, SSDP_PORT), nif);
                        joinedAny = true;
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        return joinedAny;
    }

    /**
     * Fallback for devices where IPv6 is kernel-disabled (e.g. Nvidia Shield) and Java's dual-stack MulticastSocket fails.
     */
    private void startNativeIpv4SsdpFallback() {
        if (Build.VERSION.SDK_INT < 21 || !mRunning) {
            return;
        }
        Thread nativeExact = new Thread(() -> runNativeAfInetSocket(SSDP_ADDRESS, true), "SmartTube-SSDP-NativeExact");
        nativeExact.setDaemon(true);
        nativeExact.start();

        Thread nativeWildcard = new Thread(() -> runNativeAfInetSocket("0.0.0.0", false), "SmartTube-SSDP-NativeWild");
        nativeWildcard.setDaemon(true);
        nativeWildcard.start();
    }

    @TargetApi(21)
    private void runNativeAfInetSocket(String bindIp, boolean isExact) {
        try {
            FileDescriptor fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_UDP);
            if (isExact) {
                mNativeExactFd = fd;
            } else {
                mNativeWildcardFd = fd;
            }
            try {
                Os.setsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_REUSEADDR, 1);
            } catch (Throwable ignored) {}

            InetAddress bindAddr = InetAddress.getByName(bindIp);
            Os.bind(fd, bindAddr, SSDP_PORT);
            android.util.Log.i(TAG, "Native AF_INET UDP socket bound to " + bindIp + ":" + SSDP_PORT);

            byte[] buffer = new byte[2048];
            while (mRunning && fd.valid()) {
                InetSocketAddress srcAddr = new InetSocketAddress(0);
                int len = Os.recvfrom(fd, buffer, 0, buffer.length, 0, srcAddr);
                if (len > 0 && srcAddr.getAddress() != null) {
                    String msg = new String(buffer, 0, len, StandardCharsets.UTF_8);
                    handleIncomingSsdpMessage(msg, srcAddr.getAddress(), srcAddr.getPort());
                }
            }
        } catch (Throwable e) {
            android.util.Log.w(TAG, "Native AF_INET socket (" + bindIp + ") exited: " + e.getMessage());
        }
    }

    private void listenSsdpLoop(MulticastSocket socket) {
        byte[] buffer = new byte[2048];
        while (mRunning && socket != null && !socket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                String msg = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                handleIncomingSsdpMessage(msg, packet.getAddress(), packet.getPort());
            } catch (Exception ignored) {}
        }
    }

    private void handleIncomingSsdpMessage(String msg, InetAddress clientAddr, int clientPort) {
        if (msg == null || clientAddr == null || clientPort <= 0) {
            return;
        }
        if (msg.startsWith("M-SEARCH") && (msg.contains(DIAL_ST) || msg.contains("ssdp:all") || msg.contains("upnp:rootdevice"))) {
            if (mHttpPort <= 0) {
                return;
            }
            String localIp = getLocalIpAddress();
            if (localIp == null) {
                return;
            }

            // Only suppress simultaneous duplicate socket deliveries (<35ms), never phone burst retries
            String clientKey = clientAddr.getHostAddress() + ":" + clientPort;
            long now = System.currentTimeMillis();
            synchronized (mLastReplyTimeMs) {
                if (clientKey.equals(mLastReplyClient) && (now - mLastReplyTimeMs.get()) < 35L) {
                    return;
                }
                mLastReplyClient = clientKey;
                mLastReplyTimeMs.set(now);
            }

            if ((now - mLastSearchLogMs.get()) > 5_000L) {
                mLastSearchLogMs.set(now);
                android.util.Log.i(TAG, "SSDP M-SEARCH reply -> " + clientAddr.getHostAddress() + ":" + clientPort + " (UUID=" + getActiveDeviceUuid() + ")");
            }
            String activeUuid = getActiveDeviceUuid();
            String response = "HTTP/1.1 200 OK\r\n"
                    + "LOCATION: http://" + localIp + ":" + mHttpPort + "/dd.xml\r\n"
                    + "CACHE-CONTROL: max-age=1800\r\n"
                    + "EXT:\r\n"
                    + "BOOTID.UPNP.ORG: 1\r\n"
                    + "CONFIGID.UPNP.ORG: 1\r\n"
                    + "SERVER: Cobalt/2.0 UPnP/1.1\r\n"
                    + "ST: " + DIAL_ST + "\r\n"
                    + "USN: uuid:" + activeUuid + "::" + DIAL_ST + "\r\n"
                    + "Application-URL: http://" + localIp + ":" + mHttpPort + "/apps/\r\n"
                    + "\r\n";
            byte[] respBytes = response.getBytes(StandardCharsets.UTF_8);
            boolean sent = false;
            if (Build.VERSION.SDK_INT >= 21 && mNativeWildcardFd != null && mNativeWildcardFd.valid()) {
                try {
                    Os.sendto(mNativeWildcardFd, respBytes, 0, respBytes.length, 0, clientAddr, clientPort);
                    sent = true;
                } catch (Throwable ignored) {}
            }
            if (!sent) {
                try {
                    if (mSendSocket == null || mSendSocket.isClosed()) {
                        mSendSocket = new DatagramSocket();
                    }
                    DatagramPacket reply = new DatagramPacket(respBytes, respBytes.length, clientAddr, clientPort);
                    mSendSocket.send(reply);
                } catch (Throwable e) {
                    android.util.Log.w(TAG, "M-SEARCH reply send error: " + e.getMessage());
                }
            }
        }
    }

    private void startSsdpNotifyThread() {
        Thread notifyThread = new Thread(() -> {
            try {
                LoungeService.instance().ensureDialIdentityReady();

                // Wait briefly for HTTP port and MulticastSocket to bind before the initial burst
                for (int w = 0; w < 20 && mRunning && mHttpPort <= 0; w++) {
                    Thread.sleep(100L);
                }

                boolean initialBurstDone = false;
                while (mRunning) {
                    if (mHttpPort > 0) {
                        sendSingleSsdpNotify();
                        if (!initialBurstDone) {
                            initialBurstDone = true;
                            Thread.sleep(300L);
                            sendSingleSsdpNotify();
                        }
                    }
                    Thread.sleep(15_000L);
                }
            } catch (Exception ignored) {}
        }, "SmartTube-SSDP-Notify");
        notifyThread.setDaemon(true);
        notifyThread.start();
    }

    private void sendSingleSsdpNotify() {
        try {
            String localIp = getLocalIpAddress();
            if (localIp == null || mHttpPort <= 0) {
                return;
            }
            InetAddress group = InetAddress.getByName(SSDP_ADDRESS);
            String activeUuid = getActiveDeviceUuid();
            String notifyMsg = "NOTIFY * HTTP/1.1\r\n"
                    + "HOST: " + SSDP_ADDRESS + ":" + SSDP_PORT + "\r\n"
                    + "CACHE-CONTROL: max-age=1800\r\n"
                    + "LOCATION: http://" + localIp + ":" + mHttpPort + "/dd.xml\r\n"
                    + "NT: " + DIAL_ST + "\r\n"
                    + "NTS: ssdp:alive\r\n"
                    + "SERVER: Cobalt/2.0 UPnP/1.1\r\n"
                    + "BOOTID.UPNP.ORG: 1\r\n"
                    + "CONFIGID.UPNP.ORG: 1\r\n"
                    + "USN: uuid:" + activeUuid + "::" + DIAL_ST + "\r\n"
                    + "Application-URL: http://" + localIp + ":" + mHttpPort + "/apps/\r\n"
                    + "\r\n";
            byte[] notifyBytes = notifyMsg.getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(notifyBytes, notifyBytes.length, group, SSDP_PORT);
            // Prefer MulticastSocket (bound to active LAN interface with TTL=4) so multicast reaches Wi-Fi clients reliably
            if (mWildcardSocket != null && !mWildcardSocket.isClosed()) {
                mWildcardSocket.send(packet);
            } else if (mSendSocket != null && !mSendSocket.isClosed()) {
                mSendSocket.send(packet);
            }
        } catch (Throwable ignored) {}
    }

    private void sendSsdpNotifyBurst() {
        if (!mRunning || mHttpPort <= 0) {
            return;
        }
        mHttpPool.execute(() -> {
            try {
                sendSingleSsdpNotify();
                Thread.sleep(250L);
                sendSingleSsdpNotify();
            } catch (Throwable ignored) {}
        });
    }

    private NetworkInterface getActiveNetworkInterface() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            NetworkInterface fallback = null;
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || !nif.supportsMulticast()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        String name = nif.getName() != null ? nif.getName().toLowerCase(Locale.ROOT) : "";
                        if (name.startsWith("wlan") || name.startsWith("eth")) {
                            return nif;
                        }
                        if (fallback == null) {
                            fallback = nif;
                        }
                    }
                }
            }
            return fallback;
        } catch (Exception ignored) {}
        return null;
    }

    private InetAddress getLocalInet4Address() {
        try {
            NetworkInterface active = getActiveNetworkInterface();
            if (active != null) {
                Enumeration<InetAddress> addrs = active.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr;
                    }
                }
            }
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr;
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String getLocalIpAddress() {
        InetAddress addr = getLocalInet4Address();
        return addr != null ? addr.getHostAddress() : null;
    }

    private static String extractParam(String body, String key) {
        if (body == null || body.isEmpty() || key == null) {
            return null;
        }
        String[] pairs = body.split("&");
        for (String pair : pairs) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = pair.substring(0, idx).trim();
                String v = pair.substring(idx + 1).trim();
                if (key.equalsIgnoreCase(k)) {
                    try {
                        return URLDecoder.decode(v, "UTF-8");
                    } catch (Exception e) {
                        return v;
                    }
                }
            }
        }
        return null;
    }

    private static String escapeXml(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
