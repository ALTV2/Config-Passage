package dev.configpassage.idea.editor;

import com.intellij.lang.Language;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.LanguageFileType;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Nullable;

/** Общие правила выбора подсветки для редактора файла и диалога ввода значения. */
public final class ScriptHighlighting {
    private static final Pattern SCRIPT_NAME = Pattern.compile("(?i)\\.[cm]?js(?:\"\\])?\\z");

    /** Содержит только операции над литералом и реестром типов файлов IDEA. */
    private ScriptHighlighting() {}

    /** Проверяет имя YAML-ключа или конец пути вида {@code $.data["env.js"]}, затем начало скрипта. */
    public static boolean matches(String keyOrPath, String text) {
        return SCRIPT_NAME.matcher(keyOrPath).find() || JavaScriptConfig.recognizes(text);
    }

    /** Запрашивает тип файла в IDEA при каждом открытии, чтобы учитывать подключение и отключение JS-плагина. */
    public static FileType fileType() {
        return FileTypeManager.getInstance().getFileTypeByFileName("value.js");
    }

    /** Не внедряет другой язык, если поддержка JavaScript отключена или расширение .js переназначено. */
    static @Nullable Language language() {
        return fileType() instanceof LanguageFileType file && "JavaScript".equals(file.getLanguage().getID())
                ? file.getLanguage() : null;
    }
}
