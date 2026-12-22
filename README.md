# FlectoneMiniMessage

A fast, low-allocation MiniMessage template engine and legacy color converter for Adventure 5.2+.

Compiles MiniMessage strings into flat instruction lists, JIT-compiles hot templates into JVM hidden classes, skips Adventure's AST and `Component.compact()` passes, and converts legacy/hex color codes in a single pass. Automatically falls back to Adventure `MiniMessage` on unsupported custom `Modifying` tags.

## Features

- **~90% faster and ~90% fewer heap allocations on average** across supported MiniMessage workloads (including 0% cache hit rates with cache thrashing), with automatic fallback to Adventure for custom `Modifying` tags.
- **Multi-tier JIT compiler**: compiles hot templates in the background via Janino into JVM hidden classes (`MethodHandles.Lookup.defineHiddenClassWithClassData`) with constant folding for static templates, speculative guards, and automatic deoptimization on polymorphic tag changes. Works on pure JREs without `javac`.
- **Adventure 5.2 compatible**: colors, hex, decorations, `<reset>`, `<br>`, `<gradient>`, `<rainbow>`, `<pride>`, `<transition>`, `<click>`, `<hover>` (including nested), `<insert>`, `<font>`, `<shadow>`, `PreProcess`, `Inserting`, escaping, and quoting.
- **Single-pass `LegacyColorConverter`**: converts `&a`, `§c`, `&k-&o`, `&r`, `\&`, `&&`, `&#RRGGBB`, Bungee `&x&R&R&G&G&B&B`, `<##RRGGBB>`, standalone `#RRGGBB`, and CMI `{#RRGGBB}` in one loop without regexes, with smart `FAST_RESET` so bold/italic never leak across colors, and zero allocations when nothing changes.
- **Recursive `ComponentConverter`**: cleans up foreign `Component` trees (including `TranslatableComponent` arguments and `HoverEvent.showText`) that still contain raw legacy codes or MiniMessage markup.
- **Minimal dependencies**: only `adventure-api`, `adventure-text-minimessage`, and `janino`. No Guava, no Caffeine, no `synchronized` locks.

## Benchmarks

Measured with **JMH 1.37** (`Mode.AverageTime`, `-prof gc`, 2 forks, 3 warmup + 5 measurement iterations) on **Java 25** against Adventure `5.2.0`, using default configs (`FlectoneMiniMessage.builder().build()`, bounded 4096-entry cache) and identical `TagResolver` instances.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/benchmark-cpu-dark.png">
  <img alt="CPU Latency Benchmark" src="docs/benchmark-cpu-light.png">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/benchmark-memory-dark.png">
  <img alt="Heap Allocation Benchmark" src="docs/benchmark-memory-light.png">
</picture>

| Scenario | Adventure 5.2.0 (ns/op) | FlectoneMM (ns/op) | CPU Diff | Adventure 5.2.0 (B/op) | FlectoneMM (B/op) | Memory Diff |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Chat template (cached, same resolver) | 24,313 ns | 370 ns | **-98.5%** | 78,184 B | 1,280 B | **-98.4%** |
| Simple styled chat (cached) | 2,879 ns | 14 ns | **-99.5%** | 9,688 B | 0 B | **-100.0%** |
| Gradient + bold + emoji (cached) | 5,137 ns | 13 ns | **-99.7%** | 22,984 B | 0 B | **-100.0%** |
| Legacy + hex + MiniMessage (cached) | 8,160 ns | 15 ns | **-99.8%** | 25,008 B | 0 B | **-100.0%** |
| Unique plain text (0% cache hit) | 565 ns | 51 ns | **-91.0%** | 3,160 B | 168 B | **-94.7%** |
| Unique tagged (0% cache, thrashing) | 5,449 ns | 1,334 ns | **-75.5%** | 19,668 B | 5,368 B | **-72.7%** |
| Fallback: Modifying tag (cached) | 2,861 ns | 2,963 ns | **+3.6%** | 10,720 B | 10,632 B | **-0.8%** |
| Fallback: Modifying tag (0% cache) | 2,906 ns | 2,968 ns | **+2.1%** | 10,552 B | 10,576 B | **+0.2%** |

- **Why it is faster:** skips Adventure's tokenizer/AST passes and `Component.compact()`, returns plain text directly, precompiles standard tags, and JIT-compiles hot templates into specialized hidden classes (constant-folded when static).
- **About the fallback rows:** fallback only triggers on custom third-party `Modifying` tags, which are rare in practice. Built-in `<gradient>`, `<rainbow>`, `<pride>`, `<transition>`, as well as `Placeholder.*`, `Tag.styling`, `Tag.inserting`, and `Tag.preProcessParsed`, all run on the fast path. Known modifying tags are automatically promoted to a direct guarded Adventure fallback (`FALLBACK_DIRECT`) to keep overhead near zero.

Run the benchmarks locally:

```bash
./gradlew benchmark            # Core comparison benchmark (used for the charts above)
./gradlew pulseBenchmark       # Real FlectonePulse workloads & JIT trap/deopt scenarios
./gradlew chaosBenchmark       # Extreme & chaotic config permutations
./gradlew userConfigsBenchmark # Real community user configs
```

## Installation

Available on Maven Central:

**Gradle (Groovy):**

```groovy
repositories {
    mavenCentral()
}

dependencies {
    implementation 'net.flectone:flectoneminimessage:1.0.0'
}
```

**Gradle (Kotlin):**

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("net.flectone:flectoneminimessage:1.0.0")
}
```

**Maven:**

```xml
<dependency>
    <groupId>net.flectone</groupId>
    <artifactId>flectoneminimessage</artifactId>
    <version>1.0.0</version>
</dependency>
```

## Quick Start

### 1. Basic deserialize and serialize

```java
import net.flectone.minimessage.FlectoneMiniMessage;
import net.kyori.adventure.text.Component;

FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();

Component component = mm.deserialize("<gradient:#A6D8FF:#5494FF><b>Hello world!</b></gradient>");
String serialized = mm.serialize(component);
```

### 2. Placeholders and custom resolvers

Standard Adventure `TagResolver` and `Placeholder` instances work out of the box:

```java
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

TagResolver resolver = TagResolver.resolver(
        Placeholder.unparsed("player", "Steve"),
        Placeholder.parsed("rank", "<gold>[VIP]</gold>")
);

Component msg = mm.deserialize("<rank> <aqua><player></aqua> joined the game!", resolver);
```

### 3. Legacy and hex colors

Turn on `legacyColors(true)` in `RenderOptions` to handle mixed `&`, `§`, hex, CMI, and MiniMessage in the same input:

```java
import net.flectone.minimessage.RenderOptions;

RenderOptions options = RenderOptions.builder()
        .legacyColors(true)
        .build();

Component msg = mm.deserialize(
        "&a&l[VIP] &x&F&F&5&5&0&0Steve &7» &fHello &#00ff88world <gradient:#00ffff:#ff00ff>!</gradient>",
        options
);
```

If you only need the converted MiniMessage string, call `LegacyColorConverter` directly:

```java
import net.flectone.minimessage.converter.LegacyColorConverter;

String mini = LegacyColorConverter.toMiniMessage("&a&lHello &cworld {#112233}hex");
// "<green><b>Hello <reset><red>world <color:#112233>hex"

LegacyColorConverter strict = LegacyColorConverter.builder()
        .hexStandalone(false)
        .hexCmi(false)
        .fastReset(true)
        .build();
```

### 4. Precompiling hot templates

For chat formats, tab list rows, or scoreboards that render repeatedly with different player values, compile the template once and reuse it:

```java
import net.flectone.minimessage.CompiledTemplate;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

CompiledTemplate chatTemplate = mm.compile("<hover:show_text:'Click to reply'><#A6D8FF><player></hover> <gray>» <white><message>");

// Check which tags exist in the template before building expensive resolvers
boolean needsPing = chatTemplate.presentTags().contains("ping");

Component rendered = mm.deserialize(
        chatTemplate,
        Placeholder.unparsed("player", "Alex"),
        RenderOptions.DEFAULT
);
```

### 5. Converting foreign `Component` trees

If another plugin gives you a `Component` with raw `&a` codes or unparsed `<red>` tags inside text nodes, translatable arguments, or hover text:

```java
Component foreign = Component.text("&a&lHello <gradient:red:blue>world</gradient>");
Component clean = mm.convertComponent(foreign);
```

### 6. Custom builder, cache, and render options

```java
import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.TemplateCache;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;

FlectoneMiniMessage custom = FlectoneMiniMessage.builder()
        // Pre-indexed standard tag bundle for O(1) EnumSet checks
        .tags(StandardTagIndex.bundle(
                StandardTags.color(),
                StandardTags.decorations(),
                StandardTags.gradient(),
                StandardTags.hoverEvent(),
                StandardTags.clickEvent()
        ))
        // Use your own cache (e.g. Caffeine) or TemplateCache.bounded(size) / TemplateCache.none()
        .templateCache(TemplateCache.bounded(4096))
        .defaultOptions(RenderOptions.builder()
                .legacyColors(true)
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(tag -> tag.equals("disabled_tag"))
                .build())
        .build();
```

Extra resolver utilities included in `net.flectone.minimessage.tag`:

- `StandardTagIndex.bundle(...)`: packs standard Adventure tags (and any overrides) into a single resolver with precomputed `EnumSet` tag ownership.
- `LazyTagResolver`: flat array stack of resolvers that skips rebuilding a `HashMap` on every render.
- `CachingTagResolver`: per-message cache so repeated tags like `<player_prefix>` in the same message only compute once.

### 7. JIT configuration, lifecycle, and telemetry

`FlectoneMiniMessage` implements `AutoCloseable`. Call `close()` on plugin reload or shutdown to detach caches, stop the background JIT worker thread, and allow generated hidden classes to be garbage-collected.

Configure JIT and cache behavior with `FlectoneMiniMessageProperties` (system properties override environment variables):

```java
import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.FlectoneMiniMessageProperties;
import net.flectone.minimessage.JitMetricsSnapshot;

FlectoneMiniMessageProperties props = FlectoneMiniMessageProperties.fromEnvironment()
        .toBuilder()
        .jitEnabled(true)
        .jitCompileThreshold(64)
        .build();

try (FlectoneMiniMessage engine = FlectoneMiniMessage.builder().properties(props).build()) {
    engine.deserialize("<green>Hello!");
    JitMetricsSnapshot delta = engine.drainMetricsSnapshot();
}
```

| System property | Environment variable | Default | Description |
| --- | --- | ---: | --- |
| `flectone.minimessage.jit.enabled` | `FLECTONE_MINIMESSAGE_JIT_ENABLED` | `true` | Enable or disable background JIT compilation |
| `flectone.minimessage.jit.compile-threshold` | `FLECTONE_MINIMESSAGE_JIT_COMPILE_THRESHOLD` | `64` | Renders before enqueuing JIT compilation |
| `flectone.minimessage.jit.max-active-classes` | `FLECTONE_MINIMESSAGE_JIT_MAX_ACTIVE_CLASSES` | `512` | Max live JIT-compiled hidden classes |
| `flectone.minimessage.cache.template-size` | `FLECTONE_MINIMESSAGE_CACHE_TEMPLATE_SIZE` | `4096` | Bounded template cache size (`0` disables) |
| `flectone.minimessage.metrics.enabled` | `FLECTONE_MINIMESSAGE_METRICS_ENABLED` | `true` | Enable anonymous `LongAdder` JIT telemetry |

## Testing & Verification

The test suite runs on **JUnit 6** and includes differential checks against Adventure MiniMessage, a deterministic fuzzer, nested tags, escaping, quotes, gradients, rainbows, pride flags, ZWJ emojis, pathological inputs, legacy/hex conversion, and concurrent rendering.

Clone the repository and run the tests or benchmarks directly through Gradle:

```bash
# Run the JUnit 6 test suite
./gradlew test

# Reproduce the Adventure MiniMessage vs FlectoneMiniMessage CPU and allocation benchmarks
./gradlew benchmark
```

## Requirements

- **Java 21+**
- **Adventure 5.2.0+** (`adventure-api`, `adventure-text-minimessage`)
