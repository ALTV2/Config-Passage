package dev.configpassage.idea.editor;

import com.intellij.lang.Language;
import com.intellij.lang.injection.general.Injection;
import com.intellij.lang.injection.general.LanguageInjectionContributor;
import com.intellij.lang.injection.general.SimpleInjection;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.psi.PsiElement;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import java.util.Locale;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.yaml.YAMLLanguage;
import org.jetbrains.yaml.psi.YAMLKeyValue;
import org.jetbrains.yaml.psi.YAMLScalarList;

/** Подключает штатную подсветку YAML и JavaScript в литералах {@code |}, в том числе во время индексации. */
public final class EmbeddedYamlInjection implements LanguageInjectionContributor, DumbAware {
    /** Возвращает внедрение языка для литерала. Остальные узлы остаются под управлением редактора YAML. */
    @Override
    public @Nullable Injection getInjection(@NotNull PsiElement context) {
        if (!(context instanceof YAMLScalarList literal)) return null;

        Language language = language(literal);
        return language == null ? null : new SimpleInjection(language, "", "", null);
    }

    /**
     * Выбирает язык для обоих уровней вложенности. Расширение ключа сохраняет подсветку при наборе
     * незавершённого кода. Для произвольных ключей и элементов списка проверяет содержимое блока.
     */
    static @Nullable Language language(YAMLScalarList literal) {
        ProgressManager.checkCanceled();
        String key = literal.getParent() instanceof YAMLKeyValue field && field.getValue() == literal
                ? field.getKeyText().toLowerCase(Locale.ROOT) : "";
        if (key.endsWith(".yaml") || key.endsWith(".yml")) return YAMLLanguage.INSTANCE;

        String text = literal.getTextValue();
        if (ScriptHighlighting.matches(key, text)) return ScriptHighlighting.language();

        return EmbeddedYaml.parseCollection(text, ProgressManager::checkCanceled) == null
                ? null : YAMLLanguage.INSTANCE;
    }
}
