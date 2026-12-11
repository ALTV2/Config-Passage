package dev.configpassage.idea.editor;

import com.intellij.lang.Language;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import dev.configpassage.core.yaml.YamlTemplates;
import dev.configpassage.core.yaml.YamlTemplates.Span;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.yaml.YAMLLanguage;
import org.jetbrains.yaml.YAMLTokenTypes;
import org.jetbrains.yaml.psi.YAMLScalarList;

/** Подсвечивает YAML и JavaScript во вложенных блоках {@code |}, где IDEA уже не внедряет язык повторно. */
public final class NestedYamlAnnotator implements Annotator, DumbAware {
    /** Обрабатывает только литералы внутри уже внедрённого YAML. Первый уровень подсвечивает сама IDEA. */
    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (!(element instanceof YAMLScalarList literal) || holder.isBatchMode()) return;
        if (!(literal.getContainingFile().getContext() instanceof YAMLScalarList)) return;

        Language language = EmbeddedYamlInjection.language(literal);
        if (language == null) return;

        String text = literal.getText();
        int bodyStart = text.indexOf('\n') + 1;
        if (bodyStart == 0 || bodyStart == text.length()) return;

        int offset = literal.getTextRange().getStartOffset();
        List<Span> spans = language == YAMLLanguage.INSTANCE ? YamlTemplates.find(text) : List.of();
        SyntaxHighlighter syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(language, literal.getProject(), null);
        Lexer lexer = syntax.getHighlightingLexer();
        lexer.start(YamlTemplateAnnotator.masked(text, spans), bodyStart, text.length());
        highlight(lexer, syntax, spans, offset, holder);
    }

    /** Размечает шаблоны за один проход вместе с токенами. Цвет скаляра не должен перекрыть цвет выражения. */
    private static void highlight(Lexer lexer, SyntaxHighlighter syntax, List<Span> spans, int offset, AnnotationHolder holder) {
        int next = 0;
        while (lexer.getTokenType() != null) {
            ProgressManager.checkCanceled();
            boolean template = false;
            while (next < spans.size() && spans.get(next).start() < lexer.getTokenEnd()) {
                Span span = spans.get(next++);
                if (span.start() < lexer.getTokenStart() || lexer.getTokenType() == YAMLTokenTypes.COMMENT) continue;
                YamlTemplateAnnotator.highlight(span, offset, holder);
                template = true;
            }
            if (!template) {
                TextRange range = TextRange.create(offset + lexer.getTokenStart(), offset + lexer.getTokenEnd());
                for (TextAttributesKey key : syntax.getTokenHighlights(lexer.getTokenType()))
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(range).textAttributes(key).create();
            }
            lexer.advance();
        }
    }
}
