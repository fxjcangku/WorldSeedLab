package io.github.fxjcangku.worldseedlab.client.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.fxjcangku.worldseedlab.client.probe.ClientStrataGradientProbe;
import io.github.fxjcangku.worldseedlab.client.probe.WorldProbeController;
import io.github.fxjcangku.worldseedlab.core.generation.SamplingCoverage;
import io.github.fxjcangku.worldseedlab.core.map.MapLayer;
import io.github.fxjcangku.worldseedlab.core.map.MapQuery;
import io.github.fxjcangku.worldseedlab.core.map.MapView;
import io.github.fxjcangku.worldseedlab.core.map.ObservedMapRepository;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * P48 Strictly-Loopback (127.0.0.1) Real-Time Map & Custom-Worldgen Workbench Bridge (MC 26.2 / 26.3).
 *
 * <p>Privacy & Threading Guarantees (开发习惯.md compliant):
 * <ul>
 *   <li>Opt-in only via {@code /wsl web on}; never starts automatically on world join.</li>
 *   <li>Bound strictly to {@code InetAddress.getLoopbackAddress()} ({@code 127.0.0.1}) with a
 *       per-session 128-bit random token so neither LAN peers nor cross-origin tabs can read data.</li>
 *   <li>All {@link ObservedMapRepository} disk queries run on a dedicated daemon worker thread,
 *       never touching the Minecraft client tick or Blaze3D render thread.</li>
 * </ul>
 */
public final class LocalLoopbackWebBridge {

    private static final String WORKBENCH_RESOURCE = "/assets/worldseedlab/ui/worldseedlab-live-workbench.html";
    private final WorldProbeController probe;
    private final ClientStrataGradientProbe strataProbe;
    private final AtomicReference<WorldProbeController.MapAccess> latestAccess = new AtomicReference<>();

    private HttpServer server;
    private ExecutorService ioPool;
    private String sessionToken = "";
    private int boundPort = -1;

    public LocalLoopbackWebBridge(WorldProbeController probe, ClientStrataGradientProbe strataProbe) {
        this.probe = probe;
        this.strataProbe = strataProbe;
    }

    public void updateAccessSnapshot(Optional<WorldProbeController.MapAccess> accessOpt) {
        accessOpt.ifPresent(latestAccess::set);
    }

    public synchronized String start(int preferredPort) {
        if (server != null) {
            return "本机工作台已在运行 " + url();
        }
        byte[] rnd = new byte[16];
        new SecureRandom().nextBytes(rnd);
        this.sessionToken = HexFormat.of().formatHex(rnd);

        try {
            InetSocketAddress addr = new InetSocketAddress(InetAddress.getLoopbackAddress(), preferredPort);
            try {
                this.server = HttpServer.create(addr, 0);
            } catch (IOException bindBusy) {
                this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            }
            this.boundPort = this.server.getAddress().getPort();
            this.ioPool = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "wsl-loopback-map-io");
                t.setDaemon(true);
                return t;
            });
            this.server.setExecutor(this.ioPool);
            this.server.createContext("/", this::handleRoot);
            this.server.createContext("/api/live-state", this::handleLiveState);
            this.server.start();
            return "已启动本机只读实时地图工作台 仅限 127.0.0.1 访问 " + url();
        } catch (IOException e) {
            this.server = null;
            return "启动本机工作台失败 " + e.getMessage();
        }
    }

    public synchronized String stop() {
        if (server == null) {
            return "本机实时地图工作台当前未开启";
        }
        server.stop(0);
        server = null;
        if (ioPool != null) {
            ioPool.shutdownNow();
            ioPool = null;
        }
        sessionToken = "";
        boundPort = -1;
        return "已安全关闭本机 127.0.0.1 实时地图工作台";
    }

    public synchronized String status() {
        return server == null ? "未开启 执行 /wsl web on 启动单人/多人实时地图副屏 " : ("运行中 " + url());
    }

    public synchronized String url() {
        return server == null ? "" : ("http://127.0.0.1:" + boundPort + "/?wsl_token=" + sessionToken);
    }

    private boolean authorized(URI uri) {
        String q = uri.getRawQuery();
        return q != null && !sessionToken.isEmpty() && q.contains("wsl_token=" + sessionToken);
    }

    private void handleRoot(HttpExchange ex) throws IOException {
        if (!authorized(ex.getRequestURI())) {
            sendBytes(ex, 403, "text/plain; charset=utf-8", "Forbidden: missing or invalid wsl_token".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] body;
        try (InputStream in = LocalLoopbackWebBridge.class.getResourceAsStream(WORKBENCH_RESOURCE)) {
            if (in != null) {
                String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                String liveScript = "<script>setInterval(async()=>{try{const r=await fetch('/api/live-state?wsl_token="
                        + sessionToken + "');if(r.ok&&window.wslIngestBridgePayload)window.wslIngestBridgePayload(await r.json());}catch(_){}},1000);</script></body>";
                body = html.replace("</body>", liveScript).getBytes(StandardCharsets.UTF_8);
            } else {
                body = "<html><body><h3>Missing bundled worldseedlab-live-workbench.html in resources</h3></body></html>"
                        .getBytes(StandardCharsets.UTF_8);
            }
        }
        sendBytes(ex, 200, "text/html; charset=utf-8", body);
    }

    private void handleLiveState(HttpExchange ex) throws IOException {
        if (!authorized(ex.getRequestURI())) {
            sendBytes(ex, 403, "application/json; charset=utf-8", "{\"error\":\"forbidden\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        WorldProbeController.MapAccess access = latestAccess.get();
        if (access == null) {
            sendBytes(ex, 200, "application/json; charset=utf-8",
                    "{\"ready\":false,\"message\":\"等待进入单人或多人世界并开启自动采样\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }

        ObservedMapRepository repo = new ObservedMapRepository(access.folder());
        MapQuery query = new MapQuery(access.x(), access.z(), 128, 96, MapLayer.SURFACE_BIOME, access.y());
        MapView view = repo.query(query);
        SamplingCoverage.Snapshot cov = probe.coverageStats();
        List<?> strata = strataProbe.snapshot();

        StringBuilder sb = new StringBuilder(16384);
        sb.append("{\"ready\":true")
          .append(",\"dimension\":\"").append(escapeJson(access.dimension())).append("\"")
          .append(",\"playerX\":").append(access.x())
          .append(",\"playerY\":").append(access.y())
          .append(",\"playerZ\":").append(access.z())
          .append(",\"minY\":").append(access.minY())
          .append(",\"maxY\":").append(access.maxYExclusive())
          .append(",\"probeActive\":").append(probe.active())
          .append(",\"acceptedChunks\":").append(cov.uniqueAcceptedChunks())
          .append(",\"strataSamples\":").append(strata.size())
          .append(",\"message\":\"").append(escapeJson(view.message())).append("\"")
          .append(",\"cells\":[");

        List<MapView.Cell> cells = view.cells();
        for (int i = 0; i < cells.size(); i++) {
            MapView.Cell c = cells.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"qx\":").append(c.quartX())
              .append(",\"qz\":").append(c.quartZ())
              .append(",\"y\":").append(c.surfaceY())
              .append(",\"biome\":\"").append(escapeJson(c.biomeId() == null ? "unknown" : c.biomeId())).append("\"}");
        }
        sb.append("],\"markers\":[");
        List<MapView.Marker> markers = view.markers();
        for (int i = 0; i < markers.size(); i++) {
            MapView.Marker m = markers.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"x\":").append(m.x())
              .append(",\"y\":").append(m.y())
              .append(",\"z\":").append(m.z())
              .append(",\"id\":\"").append(escapeJson(m.structureId())).append("\"}");
        }
        sb.append("]}");

        sendBytes(ex, 200, "application/json; charset=utf-8", sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange ex, int code, String contentType, byte[] data) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }
}
