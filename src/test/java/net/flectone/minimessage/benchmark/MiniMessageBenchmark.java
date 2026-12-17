package net.flectone.minimessage.benchmark;

import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.converter.LegacyColorConverter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.profile.GCProfiler;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * JMH CPU latency (ns/op) and GC allocation (B/op via {@code -prof gc}) benchmark comparing
 * Adventure's built-in {@link MiniMessage} against {@link FlectoneMiniMessage} using default
 * configurations and identical {@link TagResolver} instances.
 *
 * <p>Covers best-case cached templates, realistic pipelines, 0% cache hit rates with the default
 * bounded cache (cache thrashing), and worst-case Adventure fallbacks.</p>
 *
 * <p>Run via {@code ./gradlew benchmark}.</p>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 2, jvmArgs = {"-Xms512m", "-Xmx512m"})
@State(Scope.Benchmark)
public class MiniMessageBenchmark {

    private static final String STYLED_CHAT = "<#A6D8FF>Flectone <gray>» <white>Hello everyone on the server!";
    private static final String COMPLEX_CHAT = "<hover:show_text:'<fcolor:1>Player: <player><br><fcolor:2>Ping: 12ms'>"
            + "<click:suggest_command:'/msg <player> '><fcolor:1><player></click></hover> "
            + "<gray>» <fcolor:2><message>";
    private static final String GRADIENT_EMOJI = "<gradient:#A6D8FF:#5494FF:#FF55AA><b>Hello Flectone \uD83D\uDE80 world!</b></gradient>";
    private static final String MIXED_LEGACY = "&a&l[VIP] &x&F&F&5&5&0&0Player &7» &fHello &#00ff88world <gradient:#00ffff:#ff00ff>fast</gradient>";
    private static final String FALLBACK_TEMPLATE = "<#A6D8FF>Flectone <gray>» <upper>Hello everyone on the server!</upper>";

    private MiniMessage adventure;
    private MiniMessage adventureWithMod;
    private FlectoneMiniMessage fmm;
    private FlectoneMiniMessage fmmWithMod;
    private TagResolver chatResolver;
    private RenderOptions legacyOpts;

    private String[] uniquePlain;
    private String[] uniqueTagged;
    private String[] uniqueFallback;
    private int advPlainIndex;
    private int fmmPlainIndex;
    private int advTaggedIndex;
    private int fmmTaggedIndex;
    private int advFallbackIndex;
    private int fmmFallbackIndex;

    @Setup
    public void setup() {
        adventure = MiniMessage.miniMessage();
        fmm = FlectoneMiniMessage.builder().build();

        chatResolver = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#A6D8FF>" : "<#E6F2FF>")))
                .resolver(Placeholder.unparsed("player", "Flectone"))
                .resolver(Placeholder.unparsed("message", "Hello everyone on the server!"))
                .build();

        Modifying upperTag = (current, depth) -> current instanceof TextComponent tc
                ? tc.content(tc.content().toUpperCase(Locale.ROOT))
                : current;
        TagResolver modTags = TagResolver.builder()
                .resolver(StandardTags.defaults())
                .resolver(TagResolver.resolver("upper", (a, c) -> upperTag))
                .build();
        adventureWithMod = MiniMessage.builder().tags(modTags).build();
        fmmWithMod = FlectoneMiniMessage.builder().tags(modTags).build();

        legacyOpts = RenderOptions.builder().legacyColors(true).build();

        uniquePlain = new String[20_000];
        uniqueTagged = new String[20_000];
        uniqueFallback = new String[20_000];
        for (int i = 0; i < 20_000; i++) {
            uniquePlain[i] = "Just a plain player chat message number " + i + " without any tags.";
            uniqueTagged[i] = "<hover:show_text:'User #" + i + "'><#A6D8FF>Bot" + i + " <gray>» <white>Message #" + i + "!";
            uniqueFallback[i] = "<#A6D8FF>Bot" + i + " <gray>» <upper>Message number " + i + "!</upper>";
        }
    }

    @Benchmark
    public Component adventure_chatTemplate() {
        return adventure.deserialize(COMPLEX_CHAT, chatResolver);
    }

    @Benchmark
    public Component flectone_chatTemplate() {
        return fmm.deserialize(COMPLEX_CHAT, chatResolver);
    }

    @Benchmark
    public Component adventure_styledChat() {
        return adventure.deserialize(STYLED_CHAT);
    }

    @Benchmark
    public Component flectone_styledChat() {
        return fmm.deserialize(STYLED_CHAT);
    }

    @Benchmark
    public Component adventure_gradientEmoji() {
        return adventure.deserialize(GRADIENT_EMOJI);
    }

    @Benchmark
    public Component flectone_gradientEmoji() {
        return fmm.deserialize(GRADIENT_EMOJI);
    }

    @Benchmark
    public Component adventure_legacyPipeline() {
        return adventure.deserialize(LegacyColorConverter.toMiniMessage(MIXED_LEGACY));
    }

    @Benchmark
    public Component flectone_legacyPipeline() {
        return fmm.deserialize(MIXED_LEGACY, legacyOpts);
    }

    @Benchmark
    public Component adventure_uniquePlain() {
        return adventure.deserialize(uniquePlain[advPlainIndex++ % uniquePlain.length]);
    }

    @Benchmark
    public Component flectone_uniquePlain() {
        return fmm.deserialize(uniquePlain[fmmPlainIndex++ % uniquePlain.length]);
    }

    @Benchmark
    public Component adventure_cacheThrash() {
        return adventure.deserialize(uniqueTagged[advTaggedIndex++ % uniqueTagged.length]);
    }

    @Benchmark
    public Component flectone_cacheThrash() {
        return fmm.deserialize(uniqueTagged[fmmTaggedIndex++ % uniqueTagged.length]);
    }

    @Benchmark
    public Component adventure_fallbackCached() {
        return adventureWithMod.deserialize(FALLBACK_TEMPLATE);
    }

    @Benchmark
    public Component flectone_fallbackCached() {
        return fmmWithMod.deserialize(FALLBACK_TEMPLATE);
    }

    @Benchmark
    public Component adventure_fallbackUncached() {
        return adventureWithMod.deserialize(uniqueFallback[advFallbackIndex++ % uniqueFallback.length]);
    }

    @Benchmark
    public Component flectone_fallbackUncached() {
        return fmmWithMod.deserialize(uniqueFallback[fmmFallbackIndex++ % uniqueFallback.length]);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);

        Options options = new OptionsBuilder()
                .include(MiniMessageBenchmark.class.getSimpleName())
                .addProfiler(GCProfiler.class)
                .build();

        Collection<RunResult> results = new Runner(options).run();
        printSummaryTable(results);
    }

    private static void printSummaryTable(Collection<RunResult> results) {
        Map<String, String> scenarios = new LinkedHashMap<>();
        scenarios.put("chatTemplate", "Chat template (cached, same resolver)");
        scenarios.put("styledChat", "Simple styled chat (cached)");
        scenarios.put("gradientEmoji", "Gradient + bold + emoji (cached)");
        scenarios.put("legacyPipeline", "Legacy + hex + MiniMessage (cached)");
        scenarios.put("uniquePlain", "Unique plain text (0% cache hit)");
        scenarios.put("cacheThrash", "Unique tagged (0% cache, thrashing)");
        scenarios.put("fallbackCached", "Fallback: Modifying tag (cached)");
        scenarios.put("fallbackUncached", "Fallback: Modifying tag (0% cache)");

        Map<String, Double> nsScores = new LinkedHashMap<>();
        Map<String, Double> allocScores = new LinkedHashMap<>();

        for (RunResult runResult : results) {
            String fullName = runResult.getParams().getBenchmark();
            String methodName = fullName.substring(fullName.lastIndexOf('.') + 1);
            nsScores.put(methodName, runResult.getPrimaryResult().getScore());

            Result<?> alloc = runResult.getSecondaryResults().get("gc.alloc.rate.norm");
            allocScores.put(methodName, alloc != null ? alloc.getScore() : 0.0);
        }

        System.out.printf("%nJMH Summary | Java %s (%s) | %s (%d cores)%n%n",
                System.getProperty("java.version"),
                System.getProperty("java.vm.name"),
                System.getProperty("os.name"),
                Runtime.getRuntime().availableProcessors());

        String header = String.format("| %-38s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "Scenario", "Adventure (ns/op)", "FlectoneMM (ns/op)", "CPU Diff", "Adventure (B/op)", "FlectoneMM (B/op)", "Memory Diff");
        String divider = String.format("| %-38s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "-".repeat(38), "-".repeat(16) + ":", "-".repeat(17) + ":", "-".repeat(8) + ":",
                "-".repeat(15) + ":", "-".repeat(16) + ":", "-".repeat(10) + ":");
        System.out.println(header);
        System.out.println(divider);

        for (Map.Entry<String, String> entry : scenarios.entrySet()) {
            String key = entry.getKey();
            String label = entry.getValue();

            double advNs = nsScores.getOrDefault("adventure_" + key, 0.0);
            double fmmNs = nsScores.getOrDefault("flectone_" + key, 0.0);
            double advB = allocScores.getOrDefault("adventure_" + key, 0.0);
            double fmmB = allocScores.getOrDefault("flectone_" + key, 0.0);

            double cpuPct = advNs > 0 ? ((fmmNs - advNs) / advNs) * 100.0 : 0.0;
            double memPct = advB > 0 ? ((fmmB - advB) / advB) * 100.0 : 0.0;

            System.out.printf("| %-38s | %17s | %18s | %9s | %16s | %17s | %11s |%n",
                    label,
                    String.format("%,.0f ns", advNs),
                    String.format("%,.0f ns", fmmNs),
                    String.format("%+.1f%%", cpuPct),
                    String.format("%,.0f B", advB),
                    String.format("%,.0f B", fmmB),
                    String.format("%+.1f%%", memPct));
        }
    }

}
