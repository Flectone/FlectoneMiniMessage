package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.JitMetricsSnapshot;
import net.flectone.minimessage.JitMetricsSnapshot.CacheStats;
import net.flectone.minimessage.JitMetricsSnapshot.CompileStats;
import net.flectone.minimessage.JitMetricsSnapshot.DeoptStats;
import net.flectone.minimessage.JitMetricsSnapshot.FeatureStats;
import net.flectone.minimessage.JitMetricsSnapshot.RenderStats;
import org.jspecify.annotations.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Pure bucket classifiers, empty-snapshot factory, option-hook aggregation, and
 * {@link JitMetricsSnapshot} formatting helpers separated from {@link JitMetricsCollector}'s
 * concurrent counter state.
 */
final class JitMetricsSnapshotBuilder {

    static final String[] COMPILE_TIME_LABELS = {"<1", "1-5", "5-20", "20-100", ">100"};
    static final String[] BYTECODE_SIZE_LABELS = {"<2K", "2-6K", "6-12K", "12-24K", ">24K"};
    static final String[] OPS_COUNT_LABELS = {"1-8", "9-20", "21-50", "51-128", "129-256", ">256"};

    private static final Map<String, Long> EMPTY_COMPILE_TIME_BUCKETS = HistogramBuckets.emptyMap(COMPILE_TIME_LABELS);
    private static final Map<String, Long> EMPTY_BYTECODE_SIZE_BUCKETS = HistogramBuckets.emptyMap(BYTECODE_SIZE_LABELS);
    private static final Map<String, Long> EMPTY_OPS_COUNT_BUCKETS = HistogramBuckets.emptyMap(OPS_COUNT_LABELS);
    private static final RenderStats EMPTY_RENDER_STATS = new RenderStats(0, 0, 0, 0, 0, 0, 0, 0, 0);
    private static final CacheStats EMPTY_CACHE_STATS = new CacheStats(0, 0);
    private static final DeoptStats EMPTY_DEOPT_STATS = new DeoptStats(Map.of(), Map.of(), 0, 0, 0);
    private static final FeatureStats EMPTY_FEATURE_STATS = new FeatureStats(0, 0, 0, 0, 0, 0, 0);

    private JitMetricsSnapshotBuilder() {
    }

    static @NonNull JitMetricsSnapshot emptySnapshot(boolean emptyDefaultTagsEngine, int activeClasses) {
        CompileStats compileStats = new CompileStats(
                activeClasses,
                activeClasses,
                0, 0, 0, 0,
                Map.of(),
                Map.of(),
                0, 0,
                EMPTY_COMPILE_TIME_BUCKETS,
                EMPTY_BYTECODE_SIZE_BUCKETS,
                EMPTY_OPS_COUNT_BUCKETS
        );
        return new JitMetricsSnapshot(
                JitMetricsSnapshot.CURRENT_SCHEMA_VERSION,
                0L,
                emptyDefaultTagsEngine,
                EMPTY_RENDER_STATS,
                EMPTY_CACHE_STATS,
                compileStats,
                EMPTY_DEOPT_STATS,
                Map.of(),
                Map.of(),
                EMPTY_FEATURE_STATS,
                Map.of(),
                Map.of()
        );
    }

    static long read(@NonNull LongAdder adder, boolean drain) {
        return drain ? adder.sumThenReset() : adder.sum();
    }

    static <E extends Enum<E>> @NonNull Map<String, Long> readEnumMap(E @NonNull [] values,
                                                                      LongAdder @NonNull [] adders,
                                                                      int startIndex,
                                                                      boolean drain) {
        Map<String, Long> map = new LinkedHashMap<>();

        for (int i = startIndex; i < values.length; i++) {
            long val = read(adders[i], drain);
            if (val > 0) {
                map.put(values[i].name(), val);
            }
        }

        return Collections.unmodifiableMap(map);
    }

    static @NonNull FeatureStats buildFeatureStats(long unquotedNestedArgs,
                                                   long strayCustomClose,
                                                   long bedrockGradient,
                                                   LongAdder @NonNull [] optionHookCombos,
                                                   boolean drain) {
        long preserveOpen = 0;
        long runCmd = 0;
        long removeMissing = 0;
        long ignoreStray = 0;

        for (int mask = 1; mask < optionHookCombos.length; mask++) {
            long count = read(optionHookCombos[mask], drain);
            if (count == 0) continue;
            if ((mask & 1) != 0) preserveOpen += count;
            if ((mask & 2) != 0) runCmd += count;
            if ((mask & 4) != 0) removeMissing += count;
            if ((mask & 8) != 0) ignoreStray += count;
        }

        return new FeatureStats(
                unquotedNestedArgs,
                strayCustomClose,
                bedrockGradient,
                preserveOpen,
                runCmd,
                removeMissing,
                ignoreStray
        );
    }

    static int compileTimeBucket(long ms) {
        if (ms < 1) return 0;
        if (ms < 5) return 1;
        if (ms < 20) return 2;
        if (ms < 100) return 3;
        return 4;
    }

    static int bytecodeSizeBucket(long bytes) {
        if (bytes < 2_048) return 0;
        if (bytes < 6_144) return 1;
        if (bytes < 12_288) return 2;
        if (bytes < 24_576) return 3;
        return 4;
    }

    static int opsCountBucket(long ops) {
        if (ops <= 8) return 0;
        if (ops <= 20) return 1;
        if (ops <= 50) return 2;
        if (ops <= 128) return 3;
        if (ops <= 256) return 4;
        return 5;
    }

}
