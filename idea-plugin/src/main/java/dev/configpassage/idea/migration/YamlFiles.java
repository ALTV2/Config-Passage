package dev.configpassage.idea.migration;

import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Условия записи локальных YAML-файлов и каталогов. */
final class YamlFiles {
    /** Класс объединяет проверки формата и доступности, общей изменяемой информации у них нет. */
    private YamlFiles() {}

    /** Синхронизирует существующую часть пути с VFS в рабочем потоке, до команды записи. */
    static void prepareParent(Path file) {
        Path dir = existingParent(file);
        if (dir == null || LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir) == null) {
            throw new IllegalArgumentException("Не удалось найти каталог для нового файла: " + file);
        }
    }

    /** Возвращает ближайшую существующую часть родительского пути. */
    static Path existingParent(Path file) {
        Path parent = file.getParent();
        while (parent != null && Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) {
            parent = parent.getParent();
        }
        return parent;
    }

    /** Проверяет каталог для нового файла, в том числе когда часть родительских папок ещё отсутствует. */
    static String creationIssue(Path path, Charset charset, String text) {
        Path parent = existingParent(path);
        if (parent == null || !Files.isDirectory(parent) || !Files.isWritable(parent)) {
            return "Каталог недоступен для записи: " + path.getParent();
        }
        return encodingIssue(charset, text);
    }

    /** {@return причина потери символов при записи в требуемой кодировке, либо пустая строка} */
    static String encodingIssue(Charset charset, String text) {
        return charset.newEncoder().canEncode(text) ? "" : "Результат нельзя записать в кодировке " + charset.displayName();
    }

    /** Возвращает причину блокировки, если окончания строк на диске смешаны. В буфере IDEA они нормализованы. */
    static String formatIssue(VirtualFile file) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), file.getCharset()))) {
            return hasMixedEndings(reader) ? "В цели смешаны окончания строк" : "";
        } catch (IOException ex) {
            throw new IllegalStateException("Не удалось прочитать " + file.getPresentableUrl(), ex);
        }
    }

    /** Сравнивает каждый разделитель с первым встреченным и останавливается при первом различии. */
    private static boolean hasMixedEndings(BufferedReader reader) throws IOException {
        String firstEnding = null;
        for (int ch; (ch = reader.read()) != -1; ) {
            if (ch != '\n' && ch != '\r') {
                continue;
            }

            String lineEnding = ch == '\n' ? "\n" : readCrEnding(reader);
            if (firstEnding == null) {
                firstEnding = lineEnding;
            } else if (!firstEnding.equals(lineEnding)) {
                return true;
            }
        }
        return false;
    }

    /** После CR поглощает следующий LF в составе CRLF или оставляет следующий символ для чтения. */
    private static String readCrEnding(BufferedReader reader) throws IOException {
        reader.mark(1);
        if (reader.read() == '\n') {
            return "\r\n";
        }
        reader.reset();
        return "\r";
    }
}
