package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.ComponentFrameAssembler;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

/**
 * Runtime-resolved package and type names for generated Java sources.
 *
 * <p>Computing every class/package name reflectively guarantees 100% ShadowJar relocation safety.</p>
 */
final class GeneratedTypes {

    static final String RUNTIME_PACKAGE = JitRunner.class.getPackageName();

    static final String IMPORT_COMPILED_TEMPLATE = CompiledTemplate.class.getName();
    static final String IMPORT_RENDER_OPTIONS = RenderOptions.class.getName();
    static final String IMPORT_FRAME_ASSEMBLER = ComponentFrameAssembler.class.getName();
    static final String IMPORT_STANDARD_TAG = StandardTag.class.getName();

    static final String IMPORT_COMPONENT = Component.class.getName();
    static final String IMPORT_STYLE = Style.class.getName();
    static final String IMPORT_TEXT_COLOR = TextColor.class.getName();
    static final String IMPORT_TAG = Tag.class.getName();
    static final String IMPORT_TAG_RESOLVER = TagResolver.class.getName();

    static final String TYPE_TAG_ARGUMENT = Tag.Argument.class.getCanonicalName();
    static final String TYPE_OPEN_TAG_OP = OpenTagOp.class.getCanonicalName();

    private GeneratedTypes() {
    }

}
