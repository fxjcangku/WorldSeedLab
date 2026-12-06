package io.github.fxjcangku.worldseedlab.client.ui;

import io.github.fxjcangku.worldseedlab.core.solver.ClientQuartEvidenceArchive;
import io.github.fxjcangku.worldseedlab.core.solver.ClientStructureEvidence;
import io.github.fxjcangku.worldseedlab.core.solver.Full64BiomeCandidateSearch;
import io.github.fxjcangku.worldseedlab.core.solver.JavaBitwiseSeedSolver;
import io.github.fxjcangku.worldseedlab.core.solver.LocalSmtSeedSolver;
import io.github.fxjcangku.worldseedlab.core.solver.SeedRecoveryService;
import io.github.fxjcangku.worldseedlab.core.solver.SolverResearchInput;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 游戏内独立后台异步种子推算工作台控制器。
 */
public final class AsyncSeedWorkbench {
    private static final int VANILLA_DESERT_PYRAMID_SALT = 14357617;

    public enum EngineMode {
        AUTO_HYBRID("双引擎自动 (Z3优先+Java剪枝)"),
        PURE_JAVA("纯Java位级剪枝 (零依赖)"),
        Z3_ONLY("Z3 SMT符号求解");

        private final String label;
        EngineMode(String label) { this.label = label; }
        public String label() { return label; }
        public EngineMode next() {
            EngineMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    public enum SaltMode {
        VANILLA_PYRAMID("原版神殿Salt (14357617)"),
        EFFECTIVE_E48("未知Salt · 有效状态E48");

        private final String label;
        SaltMode(String label) { this.label = label; }
        public String label() { return label; }
        public SaltMode next() {
            SaltMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    public enum State { IDLE, RUNNING, COMPLETED, BLOCKED, CANCELLED, FAILED }

    public record Snapshot(
            State state,
            EngineMode engineMode,
            SaltMode saltMode,
            String phaseTitle,
            String detailMessage,
            float progress,
            long elapsedMillis,
            int footprintSites,
            int independentRegions,
            String activeBackendBadge,
            String trustBadge,
            List<String> candidateLines
    ) {
        public static Snapshot initial(EngineMode engine, SaltMode salt) {
            return new Snapshot(
                    State.IDLE, engine, salt,
                    "待命 · 独立后台求解器就绪",
                    "集齐至少 3 个独立区域的完整沙漠神殿轮廓后，可在当前页面一键启动非阻塞反推。",
                    0f, 0L, 0, 0, "待调度", "矿脉预测已禁用 (ready_for_mining=false)", List.of()
            );
        }
    }

    private EngineMode engineMode = EngineMode.AUTO_HYBRID;
    private SaltMode saltMode = SaltMode.VANILLA_PYRAMID;
    private final AtomicReference<Snapshot> snapshotRef =
            new AtomicReference<>(Snapshot.initial(EngineMode.AUTO_HYBRID, SaltMode.VANILLA_PYRAMID));
    private volatile AtomicBoolean activeCancelToken;
    private volatile Thread workerThread;

    public Snapshot snapshot() { return snapshotRef.get(); }
    public EngineMode engineMode() { return engineMode; }
    public SaltMode saltMode() { return saltMode; }

    public synchronized void cycleEngineMode() {
        if (isRunning()) return;
        engineMode = engineMode.next();
        Snapshot cur = snapshotRef.get();
        snapshotRef.set(new Snapshot(
                cur.state(), engineMode, saltMode, cur.phaseTitle(), cur.detailMessage(),
                cur.progress(), cur.elapsedMillis(), cur.footprintSites(), cur.independentRegions(),
                cur.activeBackendBadge(), cur.trustBadge(), cur.candidateLines()));
    }

    public synchronized void cycleSaltMode() {
        if (isRunning()) return;
        saltMode = saltMode.next();
        Snapshot cur = snapshotRef.get();
        snapshotRef.set(new Snapshot(
                cur.state(), engineMode, saltMode, cur.phaseTitle(), cur.detailMessage(),
                cur.progress(), cur.elapsedMillis(), cur.footprintSites(), cur.independentRegions(),
                cur.activeBackendBadge(), cur.trustBadge(), cur.candidateLines()));
    }

    public boolean isRunning() {
        Thread t = workerThread;
        return t != null && t.isAlive();
    }

    public synchronized void cancel() {
        AtomicBoolean token = activeCancelToken;
        if (token != null) token.set(true);
        Thread t = workerThread;
        if (t != null && t.isAlive()) t.interrupt();
    }

    public synchronized void clear() {
        if (isRunning()) return;
        snapshotRef.set(Snapshot.initial(engineMode, saltMode));
    }

    public synchronized void startAsync(Path scopedFolder, String gameVersion) {
        if (isRunning()) return;
        if (scopedFolder == null || gameVersion == null || gameVersion.isBlank()) {
            snapshotRef.set(new Snapshot(
                    State.BLOCKED, engineMode, saltMode,
                    "未挂载世界取证目录",
                    "请先进入目标世界并收集至少 3 个独立区域的结构轮廓证据。",
                    0f, 0L, 0, 0, "未启动", "未进入有效世界作用域", List.of()));
            return;
        }
        Objects.requireNonNull(scopedFolder);
        AtomicBoolean cancelToken = new AtomicBoolean(false);
        this.activeCancelToken = cancelToken;
        EngineMode chosenEngine = this.engineMode;
        SaltMode chosenSalt = this.saltMode;

        Thread worker = new Thread(
                () -> runPipeline(scopedFolder, gameVersion, chosenEngine, chosenSalt, cancelToken),
                "WorldSeedLab-StudioSolver"
        );
        worker.setDaemon(true);
        this.workerThread = worker;
        worker.start();
    }

    private void runPipeline(
            Path scopedFolder, String gameVersion,
            EngineMode chosenEngine, SaltMode chosenSalt, AtomicBoolean cancelToken
    ) {
        long t0 = System.currentTimeMillis();
        try {
            publish(State.RUNNING, chosenEngine, chosenSalt,
                    "阶段 1/3 · 正在核验本地几何轮廓证据...",
                    "扫描已落盘的沙漠神殿光栅与区域独立性（FIT / HOLDOUT 划分）",
                    0.12f, System.currentTimeMillis() - t0, 0, 0, "核验中",
                    "严格只读本地证据", List.of());

            ClientStructureEvidence.Observation obs =
                    ClientStructureEvidence.inspect(scopedFolder, gameVersion);
            int sites = obs.sites().size();
            int regions = obs.independentRegions(32);

            if (regions < 3) {
                publish(State.BLOCKED, chosenEngine, chosenSalt,
                        "几何证据尚不足以启动推算",
                        "已记录轮廓 " + sites + " 处（独立 32×32 区域 " + regions + "/3）。请继续探索并开启联合取证。",
                        0.18f, System.currentTimeMillis() - t0, sites, regions, "门控拦截",
                        "遵循 AGENTS 规范：拒绝在证据不足时盲猜种子", List.of());
                return;
            }

            if (cancelToken.get()) {
                publishCancelled(chosenEngine, chosenSalt, t0, sites, regions);
                return;
            }

            if (chosenSalt == SaltMode.EFFECTIVE_E48) {
                runEffectiveStateMode(obs, chosenEngine, chosenSalt, cancelToken, t0, sites, regions);
            } else {
                runFullRecoveryMode(scopedFolder, obs, chosenEngine, chosenSalt, cancelToken, t0, sites, regions);
            }
        } catch (Exception ex) {
            String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            publish(State.FAILED, chosenEngine, chosenSalt,
                    "后台推算异常中止", msg,
                    1f, System.currentTimeMillis() - t0, 0, 0, "执行异常",
                    "请检查本地证据完整性", List.of());
        }
    }

    private void runEffectiveStateMode(
            ClientStructureEvidence.Observation obs,
            EngineMode chosenEngine, SaltMode chosenSalt,
            AtomicBoolean cancelToken, long t0, int sites, int regions
    ) {
        publish(State.RUNNING, chosenEngine, chosenSalt,
                "阶段 2/2 · 正在反推有效结构状态 E48...",
                "不假设原版 Salt，直接求解满足 FIT/HOLDOUT 的 48 位有效偏移状态 (worldSeed + salt) mod 2^48",
                0.48f, System.currentTimeMillis() - t0, sites, regions,
                chosenEngine.label(), "EFFECTIVE_STRUCTURE_STATE_ONLY", List.of());

        SolverResearchInput input = ClientStructureEvidence.constraints(obs, 0, 0L, 1L << 48);
        String usedBackend = "纯Java位级剪枝";
        LocalSmtSeedSolver.Outcome out;

        if (chosenEngine == EngineMode.PURE_JAVA) {
            out = JavaBitwiseSeedSolver.search(input, cancelToken::get);
        } else {
            SeedRecoveryService z3Probe = new SeedRecoveryService();
            try {
                SeedRecoveryService.Result probeRes = z3Probe.recover(
                        new SeedRecoveryService.Request(obs, List.of(0), 0L, 1L << 48, null));
                out = probeRes.hypotheses().isEmpty()
                        ? new LocalSmtSeedSolver.Outcome(
                                LocalSmtSeedSolver.Status.BACKEND_FAILURE, 0, 0, 0, List.of(), "无假设结果", false)
                        : probeRes.hypotheses().getFirst().low48().outcome();
                usedBackend = "Z3 SMT QF_BV";
                if (out.status() == LocalSmtSeedSolver.Status.BACKEND_UNAVAILABLE
                        && chosenEngine == EngineMode.AUTO_HYBRID) {
                    usedBackend = "纯Java位级剪枝 (Z3未安装自动接管)";
                    out = JavaBitwiseSeedSolver.search(input, cancelToken::get);
                }
            } catch (RuntimeException | IOException e) {
                if (chosenEngine == EngineMode.AUTO_HYBRID) {
                    usedBackend = "纯Java位级剪枝 (回退接管)";
                    out = JavaBitwiseSeedSolver.search(input, cancelToken::get);
                } else {
                    out = new LocalSmtSeedSolver.Outcome(
                            LocalSmtSeedSolver.Status.BACKEND_FAILURE, 0, 0, 0, List.of(), e.getMessage(), false);
                }
            }
        }

        if (cancelToken.get() || out.status() == LocalSmtSeedSolver.Status.CANCELLED) {
            publishCancelled(chosenEngine, chosenSalt, t0, sites, regions);
            return;
        }

        List<String> lines = new ArrayList<>();
        for (LocalSmtSeedSolver.VerifiedLow48 c : out.candidates()) {
            lines.add("E48 = 0x" + c.low48Hex() + "  (FIT=" + c.fitMatches() + ", HOLDOUT=" + c.holdoutMatches() + ")");
        }
        String summary = lines.isEmpty()
                ? "状态: " + out.status() + " · " + out.description()
                : "共找到 " + lines.size() + " 个有效结构状态 E48 · " + out.description();
        publish(State.COMPLETED, chosenEngine, chosenSalt,
                "有效状态 E48 推算完成", summary, 1f, System.currentTimeMillis() - t0,
                sites, regions, usedBackend,
                "仅代表 (seed+salt) 低48位有效状态，不等同完整世界Seed", lines);
    }

    private void runFullRecoveryMode(
            Path scopedFolder, ClientStructureEvidence.Observation obs,
            EngineMode chosenEngine, SaltMode chosenSalt,
            AtomicBoolean cancelToken, long t0, int sites, int regions
    ) throws IOException {
        ClientQuartEvidenceArchive.Archive quartArchive = findOptionalQuartArchive(scopedFolder);
        SeedRecoveryService.High16Request high16Req =
                quartArchive != null ? SeedRecoveryService.High16Request.vanilla(quartArchive) : null;

        publish(State.RUNNING, chosenEngine, chosenSalt,
                quartArchive != null
                        ? "阶段 2/3 · 正在运行低48位反推 + 高16位群系分片验证..."
                        : "阶段 2/2 · 正在运行原版 Salt 低 48 位结构种子反推...",
                quartArchive != null
                        ? "已挂载 3D Quart 群系样本（" + quartArchive.samples().size() + " 点），将自动执行 65,536 高 16 位验证"
                        : "尚未导出 Quart 群系归档，本次仅推算低 48 位候选（可用 /wsl quart export 补充高16位证据）",
                0.55f, System.currentTimeMillis() - t0, sites, regions,
                chosenEngine.label(), "EXPLICIT_VANILLA_HYPOTHESIS · 禁挖矿预测", List.of());

        SeedRecoveryService.Request req = new SeedRecoveryService.Request(
                obs, List.of(VANILLA_DESERT_PYRAMID_SALT), 0L, 1L << 48, high16Req);

        String activeEngineLabel;
        SeedRecoveryService.Result res;
        if (chosenEngine == EngineMode.PURE_JAVA) {
            activeEngineLabel = "纯Java位级剪枝";
            res = new SeedRecoveryService(in -> JavaBitwiseSeedSolver.search(in, cancelToken::get)).recover(req);
        } else if (chosenEngine == EngineMode.Z3_ONLY) {
            activeEngineLabel = "Z3 SMT QF_BV";
            res = new SeedRecoveryService().recover(req);
        } else {
            activeEngineLabel = "Z3 SMT QF_BV";
            res = new SeedRecoveryService().recover(req);
            if (!res.hypotheses().isEmpty()
                    && res.hypotheses().getFirst().low48().outcome().status()
                        == LocalSmtSeedSolver.Status.BACKEND_UNAVAILABLE) {
                activeEngineLabel = "纯Java位级剪枝 (无Z3自动接管)";
                res = new SeedRecoveryService(in -> JavaBitwiseSeedSolver.search(in, cancelToken::get)).recover(req);
            }
        }

        if (cancelToken.get()) {
            publishCancelled(chosenEngine, chosenSalt, t0, sites, regions);
            return;
        }

        List<String> lines = new ArrayList<>();
        String detail = "状态: " + res.status();
        if (!res.hypotheses().isEmpty()) {
            SeedRecoveryService.HypothesisResult hyp = res.hypotheses().getFirst();
            LocalSmtSeedSolver.Outcome lowOut = hyp.low48().outcome();
            for (LocalSmtSeedSolver.VerifiedLow48 c : lowOut.candidates()) {
                lines.add("Low48 = 0x" + c.low48Hex()
                        + "  [FIT " + c.fitMatches() + " | HOLDOUT " + c.holdoutMatches() + "]");
            }
            if (hyp.high16() != null) {
                for (Full64BiomeCandidateSearch.Candidate64 c64 : hyp.high16().candidates()) {
                    lines.add("Seed64 = " + c64.signedDecimal()
                            + " (0x" + c64.hex16() + " · FIT " + c64.fitMatches()
                            + "/HOLD " + c64.holdoutMatches() + ")");
                }
                detail = "Low48 候选 " + lowOut.candidates().size()
                        + " 个 · High16 完成状态: " + hyp.high16().completion()
                        + " (" + hyp.high16().evaluations() + " 次群系前向比对)";
            } else {
                detail = "Low48 状态: " + lowOut.status()
                        + " · 候选数 " + lowOut.candidates().size() + " · " + lowOut.description();
            }
        }

        publish(State.COMPLETED, chosenEngine, chosenSalt,
                "种子恢复管线执行完毕", detail, 1f, System.currentTimeMillis() - t0,
                sites, regions, activeEngineLabel,
                res.serverSeedStatus() + " · ready_for_mining=" + res.readyForMining(),
                lines);
    }

    private static ClientQuartEvidenceArchive.Archive findOptionalQuartArchive(Path scopedFolder) {
        try (var stream = Files.list(scopedFolder)) {
            var candidate = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.contains("quart") && (n.endsWith(".properties") || n.endsWith(".txt"));
                    })
                    .findFirst();
            if (candidate.isPresent()) return ClientQuartEvidenceArchive.read(candidate.get());
        } catch (Exception ignored) {}
        return null;
    }

    private void publishCancelled(EngineMode engine, SaltMode salt, long t0, int sites, int regions) {
        publish(State.CANCELLED, engine, salt,
                "后台推算已由用户中止",
                "工作线程已安全释放，未改动任何已保存证据。",
                0f, System.currentTimeMillis() - t0, sites, regions, "已取消",
                "随时可重新发起推算", List.of());
    }

    private void publish(
            State state, EngineMode engine, SaltMode salt,
            String title, String detail, float progress, long elapsedMs,
            int sites, int regions, String backendBadge, String trustBadge, List<String> lines
    ) {
        snapshotRef.set(new Snapshot(
                state, engine, salt, title, detail, Math.clamp(progress, 0f, 1f),
                Math.max(0L, elapsedMs), sites, regions, backendBadge, trustBadge, List.copyOf(lines)));
    }
}
