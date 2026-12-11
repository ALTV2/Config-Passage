package dev.configpassage.idea.editor;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import dev.configpassage.core.yaml.YamlTemplates;
import dev.configpassage.core.yaml.YamlTemplates.Span;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.yaml.psi.YAMLBlockScalar;
import org.jetbrains.yaml.psi.YAMLFile;

/** Подсвечивает выражение целиком, даже если YAML-парсер IDEA разделил его на несколько узлов. */
public final class YamlTemplateAnnotator implements Annotator, DumbAware {
    /** У внедрённого YAML свой документ. Не заходим из родителя в тексты скриптов и другие литералы. */
    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (!(element instanceof YAMLFile file) || holder.isBatchMode()) return;
        for (Span span : YamlTemplates.find(file.getText())) {
            ProgressManager.checkCanceled();
            PsiElement leaf = file.findElementAt(span.start());
            if (leaf instanceof PsiComment || PsiTreeUtil.getParentOfType(leaf, YAMLBlockScalar.class) != null) continue;
            highlight(span, 0, holder);
        }
    }

    /** Подставляет во временную копию лексера нейтральные значения точно той же длины в UTF-16. */
    static String masked(String text, List<Span> spans) {
        if (spans.isEmpty()) return text;
        StringBuilder masked = new StringBuilder(text);
        for (Span span : spans) masked.replace(span.start(), span.end(), "x".repeat(span.end() - span.start()));
        return masked.toString();
    }

    /** Берёт цвет констант из текущей темы. В тексте документа никаких замен не происходит. */
    static void highlight(Span span, int offset, AnnotationHolder holder) {
        TextRange range = TextRange.create(offset + span.start(), offset + span.end());
        holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(range)
                .textAttributes(DefaultLanguageHighlighterColors.CONSTANT).create();
    }
}
