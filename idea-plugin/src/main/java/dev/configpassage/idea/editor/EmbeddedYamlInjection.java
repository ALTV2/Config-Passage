package dev.configpassage.idea.editor;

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

/** Подключает штатную YAML-подсветку IDEA к содержимому литерального блока {@code |}, в том числе во время индексации. */
public final class EmbeddedYamlInjection implements LanguageInjectionContributor, DumbAware {
    private static final Injection YAML = new SimpleInjection(YAMLLanguage.INSTANCE, "", "", null);

    /**
     * Определяет язык по имени поля или по содержимому литерала. Имя файла с расширением YAML
     * позволяет сохранить подсветку во время набора, пока вложенный документ ещё не завершён.
     *
     * @param context элемент синтаксического дерева внешнего документа
     * @return описание внедрения YAML или {@code null} для обычного текста и скриптов
     */
    @Override
    public @Nullable Injection getInjection(@NotNull PsiElement context) {
        if (!(context instanceof YAMLScalarList literal)) {
            return null;
        }
        if (hasYamlFileName(literal)) {
            return YAML;
        }

        return EmbeddedYaml.parseCollection(literal.getTextValue(), ProgressManager::checkCanceled) == null ? null : YAML;
    }

    /** Проверяет расширение ключа, только если литерал является его непосредственным значением. */
    private static boolean hasYamlFileName(YAMLScalarList literal) {
        if (!(literal.getParent() instanceof YAMLKeyValue field) || field.getValue() != literal) {
            return false;
        }

        String name = field.getKeyText().toLowerCase(Locale.ROOT);
        return name.endsWith(".yaml") || name.endsWith(".yml");
    }
}
