package io.github.fxjcangku.worldseedlab.core.evidence;

import io.github.fxjcangku.worldseedlab.core.solver.CustomWorldgenSeedCracker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Forensic flight recorder for Minecraft 26.2 and 26.3
 */
public final class AgentForensicRecorder {

    public static final String SCHEMA = "WSL_AGENT_TRACE_V1";
    public static final int MAX_EVENTS = 1536;
    private static final DateTimeFormatter FILE_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final Path traceOutputDir;
    private final String gameVersion;
    private final Deque<TraceEvent> ringBuffer = new ArrayDeque<>(MAX_EVENTS);
    private final Set<String> seenPinKeys = new HashSet<>();
    private volatile boolean recording = false;
    private volatile String sessionStartedIso = "";

    public enum EventKind {
        SESSION_LIFECYCLE,
        COMMAND_EXECUTION,
        COVERAGE_SNAPSHOT,
        SOLVER_STAGE,
        ANOMALY_FLAG,
        SINGLEPLAYER_BLIND_VERIFY,
        USER_FIELD_NOTE,
        INTELLIGENCE_FINDING,
        FIELD_STRUCTURE_PIN,
        STRATA_BATCH,
        END_PILLARS_10
    }

    public record TraceEvent(
            long seq,
            String timestampIso,
            EventKind kind,
            String dimension,
            String worldHash12,
            boolean singleplayer,
            String subject,
            Map<String, String> metrics
    ) {
        public TraceEvent {
            Objects.requireNonNull(timestampIso, "timestampIso");
            Objects.requireNonNull(kind, "kind");
            dimension = dimension == null ? "unknown" : dimension;
            worldHash12 = sanitizeHash(worldHash12);
            subject = sanitizeText(subject);
            metrics = metrics == null ? Map.of() : Map.copyOf(metrics);
        }
    }

    private long nextSeq = 1L;

    public AgentForensicRecorder(Path configRoot, String gameVersion) {
        this.traceOutputDir = Objects.requireNonNull(configRoot, "configRoot")
                .toAbsolutePath().normalize().resolve("agent-traces");
        this.gameVersion = Objects.requireNonNull(gameVersion, "gameVersion");
    }

    public synchronized String start(boolean singleplayer, String dimension, String worldFingerprint) {
        this.recording = true;
        this.ringBuffer.clear();
        this.seenPinKeys.clear();
        this.nextSeq = 1L;
        this.sessionStartedIso = Instant.now().toString();
        record(EventKind.SESSION_LIFECYCLE, dimension, worldFingerprint, singleplayer,
                "trace_started", Map.of("mc_version", gameVersion, "schema", SCHEMA));
        return "已开启跑图录制 后台自动静默采集基岩与防混淆深板岩 全程脱敏";
    }

    public synchronized String stop(boolean singleplayer, String dimension, String worldFingerprint) {
        if (!this.recording) {
            return "取证日志录制当前未开启";
        }
        record(EventKind.SESSION_LIFECYCLE, dimension, worldFingerprint, singleplayer,
                "trace_stopped", Map.of("buffered_events", String.valueOf(ringBuffer.size())));
        this.recording = false;
        return "已停止录制 当前缓存 " + ringBuffer.size() + " 条事件 可执行导出";
    }

    public boolean isRecording() {
        return recording;
    }

    public synchronized int bufferedCount() {
        return ringBuffer.size();
    }

    public synchronized int pinnedCount() {
        return seenPinKeys.size();
    }

    public synchronized String recordUserNote(
            String noteText,
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            int approxChunkX,
            int approxChunkZ
    ) {
        ensureAutoStarted();
        record(EventKind.USER_FIELD_NOTE, dimension, worldFingerprint, singleplayer, "developer_note", Map.of(
                "chunk_hint", approxChunkX + "," + approxChunkZ,
                "note", sanitizeText(noteText)
        ));
        return "已记入现场备注 序号 " + (nextSeq - 1) + " " + sanitizeText(noteText);
    }

    public synchronized String recordFieldStructurePin(
            String structureLabel,
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            int blockX,
            int blockY,
            int blockZ,
            String currentBiomeId
    ) {
        ensureAutoStarted();
        int cx = blockX >> 4;
        int cz = blockZ >> 4;
        String cleanLabel = sanitizeText(structureLabel).trim();
        String dedupKey = dimension + "|" + cleanLabel.toLowerCase() + "|" + cx + "," + cz;
        if (!seenPinKeys.add(dedupKey)) {
            return "当前区块 " + cx + " " + cz + " 已记过 " + cleanLabel + " 已自动跳过重复打点 累计 " + seenPinKeys.size() + " 处";
        }
        record(EventKind.FIELD_STRUCTURE_PIN, dimension, worldFingerprint, singleplayer, cleanLabel, Map.of(
                "chunk_x", String.valueOf(cx),
                "chunk_z", String.valueOf(cz),
                "block_y", String.valueOf(blockY),
                "biome", sanitizeText(currentBiomeId)
        ));
        return "已记遗迹 " + cleanLabel + " 区块 " + cx + " " + cz + " 累计 " + seenPinKeys.size() + " 处";
    }

    public synchronized String recordEndPillars(
            String worldFingerprint,
            boolean singleplayer,
            int[] heights10
    ) {
        if (heights10 == null || heights10.length != 10) {
            return "末地黑曜石柱高度数组不完整 需满 10 根";
        }
        ensureAutoStarted();
        String csv = Arrays.stream(heights10).mapToObj(String::valueOf).collect(Collectors.joining(","));
        record(EventKind.END_PILLARS_10, "minecraft:the_end", worldFingerprint, singleplayer, "end_spikes_10", Map.of(
                "heights", csv
        ));
        return "已录入末地主岛 10 根无盐黑曜石柱高度 " + csv.replace(',', ' ');
    }

    public synchronized int recordStrataSamples(
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            String gradientId,
            int anchorFullY,
            int anchorZeroY,
            List<CustomWorldgenSeedCracker.StrataSample> samples
    ) {
        if (samples == null || samples.isEmpty()) return 0;
        ensureAutoStarted();
        int batchSize = 12;
        int batches = 0;
        for (int i = 0; i < samples.size(); i += batchSize) {
            int end = Math.min(samples.size(), i + batchSize);
            StringBuilder packed = new StringBuilder(180);
            for (int j = i; j < end; j++) {
                if (j > i) packed.append(';');
                var s = samples.get(j);
                packed.append(s.x()).append(',').append(s.y()).append(',').append(s.z())
                      .append(',').append(s.isGradientBlock() ? '1' : '0');
            }
            record(EventKind.STRATA_BATCH, dimension, worldFingerprint, singleplayer, gradientId, Map.of(
                    "full_y", String.valueOf(anchorFullY),
                    "zero_y", String.valueOf(anchorZeroY),
                    "pts", packed.toString()
            ));
            batches++;
        }
        return batches;
    }

    private void ensureAutoStarted() {
        if (!this.recording) {
            this.recording = true;
            this.sessionStartedIso = Instant.now().toString();
        }
    }

    public synchronized void recordIntelligenceFinding(
            String findingType,
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            Map<String, String> details
    ) {
        ensureAutoStarted();
        record(EventKind.INTELLIGENCE_FINDING, dimension, worldFingerprint, singleplayer, findingType, details);
    }

    public synchronized void recordCommand(
            String commandSyntax,
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            long elapsedMicros,
            String outcomeSummary
    ) {
        if (!recording) return;
        record(EventKind.COMMAND_EXECUTION, dimension, worldFingerprint, singleplayer, commandSyntax, Map.of(
                "elapsed_us", String.valueOf(elapsedMicros),
                "outcome", sanitizeText(outcomeSummary)
        ));
    }

    public synchronized void recordCoverageSnapshot(
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            long acceptedChunks,
            long macroRegions,
            long quartSamples,
            long unloadedDrops,
            long diskBackpressure,
            int strataSamples,
            String topBiomesSummary
    ) {
        ensureAutoStarted();
        record(EventKind.COVERAGE_SNAPSHOT, dimension, worldFingerprint, singleplayer, "coverage_checkpoint", Map.of(
                "accepted_chunks", String.valueOf(acceptedChunks),
                "macro_regions", String.valueOf(macroRegions),
                "quart_samples", String.valueOf(quartSamples),
                "unloaded_drops", String.valueOf(unloadedDrops),
                "disk_backpressure", String.valueOf(diskBackpressure),
                "strata_samples", String.valueOf(strataSamples),
                "top_biomes", sanitizeText(topBiomesSummary)
        ));
        if (unloadedDrops > 20) {
            record(EventKind.ANOMALY_FLAG, dimension, worldFingerprint, singleplayer,
                    "HIGH_UNLOADED_CHUNK_DROPS",
                    Map.of("unloaded_drops", String.valueOf(unloadedDrops),
                           "hint", "跑图飞行速度过快导致区块在采样完成前卸载 建议稍放慢飞行速度"));
        }
        if (topBiomesSummary != null && !topBiomesSummary.isBlank() && !topBiomesSummary.contains("minecraft:")) {
            record(EventKind.ANOMALY_FLAG, dimension, worldFingerprint, singleplayer,
                    "PURE_CUSTOM_NAMESPACE_BIOMES",
                    Map.of("top_biomes", sanitizeText(topBiomesSummary),
                           "hint", "当前维度以自定义命名空间群系为主 高16位反演将走多通道岩层与折叠气候融合"));
        }
    }

    public synchronized void recordSolverStage(
            String stageName,
            String dimension,
            String worldFingerprint,
            boolean singleplayer,
            long candidatesIn,
            long candidatesOut,
            long elapsedMillis,
            String verdict
    ) {
        if (!recording) return;
        record(EventKind.SOLVER_STAGE, dimension, worldFingerprint, singleplayer, stageName, Map.of(
                "in_count", String.valueOf(candidatesIn),
                "out_count", String.valueOf(candidatesOut),
                "elapsed_ms", String.valueOf(elapsedMillis),
                "verdict", sanitizeText(verdict)
        ));
    }

    public synchronized void recordSingleplayerVerify(
            String dimension,
            String worldFingerprint,
            int strataCount,
            int survivingCount,
            boolean exactHit,
            String verdict
    ) {
        record(EventKind.SINGLEPLAYER_BLIND_VERIFY, dimension, worldFingerprint, true, "sp_blind_verify", Map.of(
                "strata_samples", String.valueOf(strataCount),
                "surviving_sisters", String.valueOf(survivingCount),
                "exact_hit", String.valueOf(exactHit),
                "verdict", sanitizeText(verdict)
        ));
    }

    private void record(
            EventKind kind, String dim, String fp, boolean sp, String subject, Map<String, String> metrics
    ) {
        if (ringBuffer.size() >= MAX_EVENTS) {
            ringBuffer.removeFirst();
        }
        ringBuffer.addLast(new TraceEvent(
                nextSeq++, Instant.now().toString(), kind, dim, fp, sp, subject, metrics
        ));
    }

    public synchronized String exportAgentBundle() {
        if (ringBuffer.isEmpty()) {
            return "当前尚无记录 请先按 F9 点击一键开跑或输入 /wsl 开始";
        }
        try {
            Files.createDirectories(traceOutputDir);
            String stamp = FILE_TS.format(Instant.now());
            Path jsonlPath = traceOutputDir.resolve("wsl-agent-trace-" + stamp + ".jsonl");
            Path mdPath = traceOutputDir.resolve("wsl-agent-brief-" + stamp + ".md");

            List<TraceEvent> snap = new ArrayList<>(ringBuffer);
            StringBuilder jsonLines = new StringBuilder(snap.size() * 200);
            for (TraceEvent ev : snap) {
                jsonLines.append(toJsonLine(ev)).append('\n');
            }
            Files.writeString(jsonlPath, jsonLines.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.writeString(mdPath, buildMarkdownBrief(snap, jsonlPath.getFileName().toString()),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            return "已导出取证包 " + mdPath.getFileName() + " 与 " + jsonlPath.getFileName();
        } catch (IOException e) {
            return "导出诊断包失败 " + e.getMessage();
        }
    }

    private String buildMarkdownBrief(List<TraceEvent> events, String jsonlName) {
        long pinCount = events.stream().filter(e -> e.kind() == EventKind.FIELD_STRUCTURE_PIN).count();
        long strataBatches = events.stream().filter(e -> e.kind() == EventKind.STRATA_BATCH).count();
        long pillarEvents = events.stream().filter(e -> e.kind() == EventKind.END_PILLARS_10).count();
        long anomalies = events.stream().filter(e -> e.kind() == EventKind.ANOMALY_FLAG).count();
        StringBuilder md = new StringBuilder(4096);
        md.append("# WorldSeedLab Server Field Run Report\n\n")
          .append("- Minecraft Version ").append(gameVersion).append("\n")
          .append("- Session Started ").append(sessionStartedIso).append("\n")
          .append("- Total Events ").append(events.size()).append(" Pins ")
          .append(pinCount).append(" Strata Batches ").append(strataBatches)
          .append(" End Pillars ").append(pillarEvents)
          .append(" Anomalies ").append(anomalies).append("\n")
          .append("- Raw Solver Input ").append(jsonlName).append("\n\n");

        for (TraceEvent ev : events) {
            if (ev.kind() != EventKind.STRATA_BATCH) {
                md.append("- ").append(ev.seq()).append(" ").append(ev.kind()).append(" ")
                  .append(ev.dimension()).append(" ").append(ev.worldHash12()).append(" ")
                  .append(ev.subject()).append(" ").append(ev.metrics()).append('\n');
            }
        }
        if (strataBatches > 0) {
            md.append("\n- STRATA_BATCH 已内嵌 ").append(strataBatches)
              .append(" 批多通道岩层样本于 ").append(jsonlName).append("\n");
        }
        return md.toString();
    }

    private static String toJsonLine(TraceEvent ev) {
        StringBuilder sb = new StringBuilder(280);
        sb.append("{\"schema\":\"").append(SCHEMA).append('"')
          .append(",\"seq\":").append(ev.seq())
          .append(",\"ts\":\"").append(ev.timestampIso()).append('"')
          .append(",\"kind\":\"").append(ev.kind()).append('"')
          .append(",\"dim\":\"").append(escape(ev.dimension())).append('"')
          .append(",\"world12\":\"").append(escape(ev.worldHash12())).append('"')
          .append(",\"sp\":").append(ev.singleplayer())
          .append(",\"subject\":\"").append(escape(ev.subject())).append('"')
          .append(",\"metrics\":{");
        int i = 0;
        for (Map.Entry<String, String> kv : ev.metrics().entrySet()) {
            if (i++ > 0) sb.append(',');
            sb.append('"').append(escape(kv.getKey())).append("\":\"").append(escape(kv.getValue())).append('"');
        }
        sb.append("}}");
        return sb.toString();
    }

    private static String sanitizeHash(String fp) {
        if (fp == null || fp.isBlank()) return "uninitialized";
        String clean = fp.replaceAll("[^0-9a-fA-F]", "");
        return clean.length() <= 12 ? clean : clean.substring(0, 12);
    }

    private static String sanitizeText(String s) {
        if (s == null) return "";
        String scrubbed = s.replaceAll("([A-Za-z]:\\\\\\\\[^\\s]+|/home/[^\\s]+|/Users/[^\\s]+)", "REDACTED_PATH")
                           .replaceAll("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b", "REDACTED_IP");
        return scrubbed.length() <= 280 ? scrubbed : scrubbed.substring(0, 280);
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }
}
