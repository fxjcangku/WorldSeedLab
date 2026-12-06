package io.github.fxjcangku.worldseedlab.core.solver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基岩层（Bedrock）低 48 位逆向反推与完整 64 位恢复闭环求解器。
 */
public final class BedrockLow48Solver {
    private static final long MASK48 = LegacyLcg48.MASK;
    private static final Pattern HEX_48 = Pattern.compile("#x([0-9a-fA-F]{12})");
    private static final int MAX_SMT_OUTPUT_BYTES = 64 * 1024;

    private BedrockLow48Solver() {}

    public record Sample(int x, int y, int z, boolean bedrock) {
        public BedrockRandomModel.PositiveBlock toPositiveBlock() {
            return new BedrockRandomModel.PositiveBlock(x, y, z);
        }

        public long chunkKey() {
            return (((long) (x >> 4)) << 32) ^ ((z >> 4) & 0xFFFF_FFFFL);
        }
    }

    public record Low48Candidate(long worldLow48, long namedStateLow48, int fitMatches, int holdoutMatches) {
        public Low48Candidate {
            if (worldLow48 < 0 || worldLow48 > MASK48 || namedStateLow48 < 0 || namedStateLow48 > MASK48) {
                throw new IllegalArgumentException("low48 out of range");
            }
        }

        public String hex12() {
            return String.format("%012x", worldLow48);
        }
    }

    public record Low48Outcome(
            LocalSmtSeedSolver.Status status,
            String engineUsed,
            long evaluationsOrCalls,
            long rejectedByHoldout,
            List<Low48Candidate> candidates,
            String description
    ) {}

    public record Full64Outcome(
            Low48Outcome low48Outcome,
            List<Full64BiomeCandidateSearch.Candidate64> full64Candidates,
            long high16Evaluations,
            boolean completeHigh16ForAllCandidates
    ) {}

    public static void validateSamples(
            BedrockRandomModel.GradientRule rule,
            List<Sample> fit,
            List<Sample> holdout
    ) {
        Objects.requireNonNull(rule);
        Objects.requireNonNull(fit);
        Objects.requireNonNull(holdout);
        if (fit.size() < 20 || fit.size() > 2048) {
            throw new IllegalArgumentException("bedrock fit samples must be 20..2048");
        }
        if (holdout.size() < 8 || holdout.size() > 2048) {
            throw new IllegalArgumentException("bedrock holdout samples must be 8..2048");
        }
        int minY = Math.min(rule.trueAtAndBelow(), rule.falseAtAndAbove());
        int maxY = Math.max(rule.trueAtAndBelow(), rule.falseAtAndAbove());
        Set<Long> fitChunks = new HashSet<>();
        for (Sample s : fit) {
            Objects.requireNonNull(s);
            if (s.y() <= minY || s.y() >= maxY) {
                throw new IllegalArgumentException("bedrock fit sample y outside gradient interior: " + s.y());
            }
            fitChunks.add(s.chunkKey());
        }
        if (fitChunks.size() < 2) {
            throw new IllegalArgumentException("bedrock fit samples must span at least 2 chunks");
        }
        for (Sample s : holdout) {
            Objects.requireNonNull(s);
            if (s.y() <= minY || s.y() >= maxY) {
                throw new IllegalArgumentException("bedrock holdout sample y outside gradient interior: " + s.y());
            }
            if (fitChunks.contains(s.chunkKey())) {
                throw new IllegalArgumentException("bedrock holdout chunk overlaps fit chunk");
            }
        }
    }

    public static Low48Outcome solveLegacyLow48(
            BedrockRandomModel.GradientRule rule,
            List<Sample> fit,
            List<Sample> holdout,
            CandidateSeedSearch.SearchWindow javaFallbackWindow,
            BooleanSupplier cancelled
    ) {
        validateSamples(rule, fit, holdout);
        Objects.requireNonNull(javaFallbackWindow);
        Objects.requireNonNull(cancelled);

        Low48Outcome z3Outcome = solveLegacyViaZ3(
                rule, fit, holdout, javaFallbackWindow.maximumResults(),
                javaFallbackWindow.timeoutMillis(), cancelled);
        if (z3Outcome.status() != LocalSmtSeedSolver.Status.BACKEND_UNAVAILABLE) {
            return z3Outcome;
        }
        return solveLegacyWindowJava(rule, fit, holdout, javaFallbackWindow, cancelled);
    }

    public static Low48Outcome solveLegacyViaZ3(
            BedrockRandomModel.GradientRule rule,
            List<Sample> fit,
            List<Sample> holdout,
            int maxResults,
            long timeoutMillis,
            BooleanSupplier cancelled
    ) {
        validateSamples(rule, fit, holdout);
        String z3Binary = findZ3Executable();
        if (z3Binary == null) {
            return new Low48Outcome(
                    LocalSmtSeedSolver.Status.BACKEND_UNAVAILABLE, "Z3_UNAVAILABLE",
                    0, 0, List.of(), "未检测到本地 z3 可执行文件");
        }

        long deadline = System.nanoTime() + Math.max(500L, timeoutMillis) * 1_000_000L;
        List<Long> excludedNamedStates = new ArrayList<>();
        Set<Long> seenWorldLow48 = new LinkedHashSet<>();
        List<Low48Candidate> results = new ArrayList<>();
        long rejectedByHoldout = 0;
        int calls = 0;

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("wsl-bedrock-smt-");
            while (results.size() < Math.max(1, maxResults)) {
                if (cancelled.getAsBoolean()) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.CANCELLED, "Z3_QF_BV",
                            calls, rejectedByHoldout, List.copyOf(results), "基岩Z3求解已取消");
                }
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, "Z3_QF_BV",
                            calls, rejectedByHoldout, List.copyOf(results), "基岩Z3求解达到超时上限");
                }

                Path queryFile = tempDir.resolve("bedrock_" + calls + ".smt2");
                Files.writeString(queryFile, buildLegacySmt2(rule, fit, excludedNamedStates), StandardCharsets.UTF_8);
                calls++;

                ProcessBuilder pb = new ProcessBuilder(
                        z3Binary, "-smt2", "-memory:512", queryFile.toAbsolutePath().toString());
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                boolean finished = proc.waitFor(Math.min(remainingMs, 30_000L), TimeUnit.MILLISECONDS);
                if (!finished) {
                    proc.destroyForcibly();
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, "Z3_QF_BV",
                            calls, rejectedByHoldout, List.copyOf(results), "单次Z3进程超时");
                }
                String output = readBounded(proc.getInputStream());
                if (output.startsWith("unsat") || output.contains("\nunsat")) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.BOUNDED_MODEL_EXHAUSTED, "Z3_QF_BV",
                            calls, rejectedByHoldout, List.copyOf(results),
                            "Z3已完成全部48位基岩状态空间精确求解");
                }
                if (!output.startsWith("sat") && !output.contains("\nsat")) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, "Z3_QF_BV",
                            calls, rejectedByHoldout, List.copyOf(results), "Z3返回未知状态");
                }

                Matcher m = HEX_48.matcher(output);
                if (!m.find()) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.BACKEND_FAILURE, "Z3_QF_BV",
                            calls, rejectedByHoldout, List.copyOf(results), "未能解析Z3模型中的48位状态值");
                }
                long namedState48 = Long.parseUnsignedLong(m.group(1), 16) & MASK48;
                excludedNamedStates.add(namedState48);

                if (!matchesNamedStateAll(namedState48, rule, fit)) continue;
                List<Long> worldLow48List = BedrockRandomModel.recoverLegacyWorldLow48(
                        namedState48, rule.randomName());
                for (long worldLow48 : worldLow48List) {
                    if (!seenWorldLow48.add(worldLow48)) continue;
                    int holdoutPassed = countWorldLow48Matches(worldLow48, rule, holdout);
                    if (holdoutPassed < holdout.size()) {
                        rejectedByHoldout++;
                        continue;
                    }
                    results.add(new Low48Candidate(worldLow48, namedState48, fit.size(), holdoutPassed));
                    if (results.size() >= maxResults) {
                        return new Low48Outcome(
                                LocalSmtSeedSolver.Status.RESULT_CAP, "Z3_QF_BV",
                                calls, rejectedByHoldout, List.copyOf(results), "基岩Z3求解达到结果上限");
                    }
                }
            }
            return new Low48Outcome(
                    LocalSmtSeedSolver.Status.RESULT_CAP, "Z3_QF_BV",
                    calls, rejectedByHoldout, List.copyOf(results), "基岩Z3求解完成");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Low48Outcome(
                    LocalSmtSeedSolver.Status.CANCELLED, "Z3_QF_BV",
                    calls, rejectedByHoldout, List.copyOf(results), "基岩Z3求解线程中断");
        } catch (IOException e) {
            return new Low48Outcome(
                    LocalSmtSeedSolver.Status.BACKEND_FAILURE, "Z3_QF_BV",
                    calls, rejectedByHoldout, List.copyOf(results), "基岩Z3进程I/O失败: " + e.getMessage());
        } finally {
            cleanupTempDir(tempDir);
        }
    }

    public static Low48Outcome solveLegacyWindowJava(
            BedrockRandomModel.GradientRule rule,
            List<Sample> fit,
            List<Sample> holdout,
            CandidateSeedSearch.SearchWindow window,
            BooleanSupplier cancelled
    ) {
        validateSamples(rule, fit, holdout);
        Objects.requireNonNull(window);
        Objects.requireNonNull(cancelled);

        int nFit = fit.size();
        long[] coordXor = new long[nFit];
        int[] thresholds = new int[nFit];
        boolean[] expectLess = new boolean[nFit];
        for (int i = 0; i < nFit; i++) {
            Sample s = fit.get(i);
            coordXor[i] = (BedrockRandomModel.coordinateSeed(s.x(), s.y(), s.z()) ^ LegacyLcg48.MULTIPLIER) & MASK48;
            thresholds[i] = BedrockRandomModel.threshold24(rule, s.y());
            expectLess[i] = s.bedrock() != rule.inverted();
        }

        long deadline = System.nanoTime() + Math.max(1L, window.timeoutMillis()) * 1_000_000L;
        long maxEvals = window.maximumEvaluations();
        int maxResults = window.maximumResults();
        long evals = 0;
        long rejectedByHoldout = 0;
        List<Low48Candidate> results = new ArrayList<>();

        for (long worldLow48 = window.startInclusive(); worldLow48 < window.endExclusive(); worldLow48++) {
            if ((evals & 0x3FFL) == 0) {
                if (cancelled.getAsBoolean()) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.CANCELLED, "JAVA_WINDOW",
                            evals, rejectedByHoldout, List.copyOf(results), "纯Java基岩窗口扫描已取消");
                }
                if (System.nanoTime() >= deadline || evals >= maxEvals) {
                    return new Low48Outcome(
                            LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, "JAVA_WINDOW",
                            evals, rejectedByHoldout, List.copyOf(results), "纯Java基岩窗口扫描达到预算上限");
                }
            }
            evals++;
            long namedState = BedrockRandomModel.legacyNamedState(worldLow48, rule.randomName());
            boolean fitOk = true;
            for (int i = 0; i < nFit; i++) {
                long internal = (namedState ^ coordXor[i]) & MASK48;
                int f24 = (int) (((internal * LegacyLcg48.MULTIPLIER + LegacyLcg48.ADDEND) & MASK48) >>> 24);
                if ((f24 < thresholds[i]) != expectLess[i]) {
                    fitOk = false;
                    break;
                }
            }
            if (!fitOk) continue;

            int holdoutPassed = countWorldLow48Matches(worldLow48, rule, holdout);
            if (holdoutPassed < holdout.size()) {
                rejectedByHoldout++;
                continue;
            }
            results.add(new Low48Candidate(worldLow48, namedState, nFit, holdoutPassed));
            if (results.size() >= maxResults) {
                return new Low48Outcome(
                        LocalSmtSeedSolver.Status.RESULT_CAP, "JAVA_WINDOW",
                        evals, rejectedByHoldout, List.copyOf(results), "纯Java基岩窗口扫描达到结果上限");
            }
        }
        return new Low48Outcome(
                LocalSmtSeedSolver.Status.BOUNDED_MODEL_EXHAUSTED, "JAVA_WINDOW",
                evals, rejectedByHoldout, List.copyOf(results), "纯Java基岩窗口扫描完成");
    }

    public static Full64Outcome recoverFull64(
            BedrockRandomModel.GradientRule legacyRule,
            List<Sample> legacyFit,
            List<Sample> legacyHoldout,
            BedrockRandomModel.GradientRule xoroshiroRule,
            List<BedrockRandomModel.PositiveBlock> xoroshiroFit,
            List<BedrockRandomModel.PositiveBlock> xoroshiroHoldout,
            CandidateSeedSearch.SearchWindow low48Window,
            Full64BiomeCandidateSearch.SearchBudget high16Budget,
            BooleanSupplier cancelled
    ) {
        Low48Outcome low48 = solveLegacyLow48(legacyRule, legacyFit, legacyHoldout, low48Window, cancelled);
        if (low48.candidates().isEmpty() || xoroshiroFit == null || xoroshiroFit.size() < 32) {
            return new Full64Outcome(low48, List.of(), 0L, false);
        }
        List<Full64BiomeCandidateSearch.Candidate64> all64 = new ArrayList<>();
        long totalEvals = 0L;
        boolean allComplete = true;
        for (Low48Candidate c : low48.candidates()) {
            BedrockHigh16Search.Outcome hi = BedrockHigh16Search.search(
                    c.worldLow48(), xoroshiroRule, xoroshiroFit, xoroshiroHoldout, high16Budget, cancelled);
            totalEvals += hi.evaluations();
            if (!hi.completeHigh16Domain(high16Budget)) allComplete = false;
            all64.addAll(hi.candidates());
        }
        return new Full64Outcome(low48, List.copyOf(all64), totalEvals, allComplete);
    }

    private static String buildLegacySmt2(
            BedrockRandomModel.GradientRule rule,
            List<Sample> fit,
            List<Long> excludedNamedStates
    ) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("(set-logic QF_BV)\n(declare-const named48 (_ BitVec 48))\n");
        for (long ex : excludedNamedStates) {
            sb.append("(assert (not (= named48 ").append(bv48(ex)).append(")))\n");
        }
        for (Sample s : fit) {
            long cXor = (BedrockRandomModel.coordinateSeed(s.x(), s.y(), s.z()) ^ LegacyLcg48.MULTIPLIER) & MASK48;
            int threshold = BedrockRandomModel.threshold24(rule, s.y());
            boolean expectLess = s.bedrock() != rule.inverted();
            String stepped = "(bvadd (bvmul (bvxor named48 " + bv48(cXor) + ") "
                    + bv48(LegacyLcg48.MULTIPLIER) + ") " + bv48(LegacyLcg48.ADDEND) + ")";
            String top24 = "((_ extract 47 24) " + stepped + ")";
            String th24 = String.format("#x%06x", threshold & 0xFF_FFFF);
            sb.append(expectLess ? "(assert (bvult " : "(assert (bvuge ")
                    .append(top24).append(' ').append(th24).append("))\n");
        }
        sb.append("(check-sat)\n(get-value (named48))\n");
        return sb.toString();
    }

    private static String bv48(long v) {
        return String.format("#x%012x", v & MASK48);
    }

    private static boolean matchesNamedStateAll(long namedState48, BedrockRandomModel.GradientRule rule, List<Sample> samples) {
        for (Sample s : samples) {
            int f24 = BedrockRandomModel.legacyNextFloat24(namedState48, s.x(), s.y(), s.z());
            boolean predicted = (f24 < BedrockRandomModel.threshold24(rule, s.y())) != rule.inverted();
            if (predicted != s.bedrock()) return false;
        }
        return true;
    }

    private static int countWorldLow48Matches(long worldLow48, BedrockRandomModel.GradientRule rule, List<Sample> samples) {
        int matched = 0;
        for (Sample s : samples) {
            boolean predicted = BedrockRandomModel.predictsBedrock(
                    worldLow48, BedrockRandomModel.Algorithm.LEGACY, rule, s.toPositiveBlock());
            if (predicted == s.bedrock()) matched++;
        }
        return matched;
    }

    private static String findZ3Executable() {
        String envPath = System.getenv("PATH");
        if (envPath == null || envPath.isBlank()) return null;
        String[] names = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? new String[]{"z3.exe", "z3"} : new String[]{"z3"};
        for (String dir : envPath.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) continue;
            for (String name : names) {
                Path p = Path.of(dir, name);
                if (Files.isRegularFile(p) && Files.isExecutable(p)) return p.toAbsolutePath().toString();
            }
        }
        return null;
    }

    private static String readBounded(InputStream in) throws IOException {
        return new String(in.readNBytes(MAX_SMT_OUTPUT_BYTES), StandardCharsets.UTF_8);
    }

    private static void cleanupTempDir(Path dir) {
        if (dir == null) return;
        try (var stream = Files.list(dir)) {
            stream.forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
            Files.deleteIfExists(dir);
        } catch (IOException ignored) {}
    }
}
