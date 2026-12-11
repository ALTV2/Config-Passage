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
import org.jetbrains.annotations.NotNull;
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

        SyntaxHighlighter syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(language, literal.getProject(), null);
        Lexer lexer = syntax.getHighlightingLexer();
        lexer.start(text, bodyStart, text.length());
        highlight(lexer, syntax, literal.getTextRange().getStartOffset(), holder);
    }

    /**
     * Использует исходные отступы и позиции токенов после заголовка блока. IDEA сама переводит
     * диапазоны из координат вложенного документа в координаты открытого файла.
     */
    private static void highlight(Lexer lexer, SyntaxHighlighter syntax, int offset, AnnotationHolder holder) {
        while (lexer.getTokenType() != null) {
            ProgressManager.checkCanceled();
            for (TextAttributesKey key : syntax.getTokenHighlights(lexer.getTokenType())) {
                TextRange range = TextRange.create(offset + lexer.getTokenStart(), offset + lexer.getTokenEnd());
                holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(range).textAttributes(key).create();
            }
            lexer.advance();
        }
    }
}
