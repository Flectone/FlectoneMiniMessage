# FlectoneMiniMessage

A fast, low-allocation MiniMessage template engine and legacy color converter for Adventure 5.2+.

Compiles MiniMessage strings into flat instruction lists, skips Adventure's AST and `Component.compact()` passes, and converts legacy/hex color codes in a single pass. Automatically falls back to Adventure `MiniMessage` on unsupported custom `Modifying` tags.

## Features

- **83%-95% faster and 79%-97% fewer heap allocations** on supported MiniMessage workloads (including 0% cache hit rates with cache thrashing), with automatic fallback to Adventure for custom `Modifying` tags.
- **Adventure 5.2 compatible**: colors, hex, decorations, `<reset>`, `<br>`, `<gradient>`, `<rainbow>`, `<pride>`, `<transition>`, `<click>`, `<hover>` (including nested), `<insert>`, `<font>`, `<shadow>`, `PreProcess`, `Inserting`, escaping, and quoting.
- **Single-pass `LegacyColorConverter`**: converts `&a`, `§c`, `&k-&o`, `&r`, `\&`, `&&`, `&#RRGGBB`, Bungee `&x&R&R&G&G&B&B`, `<##RRGGBB>`, standalone `#RRGGBB`, and CMI `{#RRGGBB}` in one loop without regexes, with smart `FAST_RESET` so bold/italic never leak across colors, and zero allocations when nothing changes.
- **Recursive `ComponentConverter`**: cleans up foreign `Component` trees (including `TranslatableComponent` arguments and `HoverEvent.showText`) that still contain raw legacy codes or MiniMessage markup.
- **Minimal dependencies**: only `adventure-api` and `adventure-text-minimessage`. No Guava, no Caffeine, no `synchronized` locks.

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
| Chat template (cached, same resolver) | 22,665 ns | 1,076 ns | **-95.3%** | 76,448 B | 3,368 B | **-95.6%** |
| Simple styled chat (cached) | 2,749 ns | 158 ns | **-94.2%** | 9,616 B | 1,304 B | **-86.4%** |
| Gradient + bold + emoji (cached) | 4,946 ns | 748 ns | **-84.9%** | 22,824 B | 4,760 B | **-79.1%** |
| Legacy + hex + MiniMessage (cached) | 6,919 ns | 978 ns | **-85.9%** | 24,576 B | 3,896 B | **-84.1%** |
| Unique plain text (0% cache hit) | 541 ns | 41 ns | **-92.4%** | 3,160 B | 88 B | **-97.2%** |
| Unique tagged (0% cache, thrashing) | 5,154 ns | 854 ns | **-83.4%** | 19,500 B | 3,740 B | **-80.8%** |
| Fallback: Modifying tag (cached) | 2,818 ns | 3,574 ns | **+26.8%** | 10,600 B | 11,368 B | **+7.2%** |
| Fallback: Modifying tag (0% cache) | 2,810 ns | 4,101 ns | **+45.9%** | 10,408 B | 12,820 B | **+23.2%** |

- **Why it is faster:** skips Adventure's tokenizer/AST passes and `Component.compact()`, returns plain text directly, precompiles standard tags, and caches templates across repeated renders.
- **About the fallback rows:** fallback only triggers on custom third-party `Modifying` tags, which are rare in practice. Built-in `<gradient>`, `<rainbow>`, `<pride>`, `<transition>`, as well as `Placeholder.*`, `Tag.styling`, `Tag.inserting`, and `Tag.preProcessParsed`, all run on the fast path.

Run the benchmark locally:

```bash
./gradlew benchmark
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
