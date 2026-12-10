package dev.configpassage.idea.migration;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;

/**
 * Согласованный снимок открытого в IDEA текста и метаданных файла для проверки перед применением.
 *
 * @param file локальный файл в виртуальной файловой системе IDEA
 * @param document буфер, включая ещё не записанный на диск текст
 * @param text содержимое буфера в момент сравнения
 * @param stamp версия буфера
 * @param charset кодировка файла при чтении
 * @param disk идентификатор, размер и время изменения файла на диске
 */
public record EditorSnapshot(VirtualFile file, Document document, String text, long stamp,
                             Charset charset, BasicFileAttributes disk) {
    static final String READ_ONLY = "Цель доступна только для чтения";

    /** Обновляет файл в VFS и считывает полный документ под блокировкой чтения IDEA. */
    static EditorSnapshot capture(Path path) {
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (file == null) {
            throw new IllegalStateException("Файл отсутствует: " + path);
        }

        BasicFileAttributes disk = attributes(path);
        return ReadAction.nonBlocking(() -> {
            FileDocumentManager manager = FileDocumentManager.getInstance();
            Document document = manager.getDocument(file);
            if (document == null || manager.isPartialPreviewOfALargeFile(document)) {
                throw new IllegalArgumentException("Не удалось открыть полный текст файла " + path);
            }
            return new EditorSnapshot(file, document, document.getText(), document.getModificationStamp(), file.getCharset(), disk);
        }).executeSynchronously();
    }

    /** Сверяет путь, буфер, кодировку и метаданные диска, чтобы не затереть правки после сравнения. */
    boolean current(Path path) {
        if (!file.isValid() || !file.toNioPath().equals(path) || stamp != document.getModificationStamp()
                || !charset.equals(file.getCharset()) || !file.equals(FileDocumentManager.getInstance().getFile(document))) {
            return false;
        }

        BasicFileAttributes now = attributes(path);
        return Objects.equals(disk.fileKey(), now.fileKey()) && disk.size() == now.size()
                && disk.lastModifiedTime().equals(now.lastModifiedTime());
    }

    /** Читает метаданные локального файла без перехода по символическим ссылкам. */
    private static BasicFileAttributes attributes(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException ex) {
            throw new IllegalStateException("Не удалось проверить файл " + path, ex);
        }
    }

    /** Для изменённой цели проверяет доступность, представимость символов и исходные окончания строк. */
    String writeIssue(String output, boolean changed, String formatIssue) {
        if (!changed) {
            return "";
        }
        if (!writable()) {
            return READ_ONLY;
        }

        String issue = YamlFiles.encodingIssue(charset, output);
        return issue.isEmpty() ? formatIssue : issue;
    }

    /** {@return разрешают ли запись буфер редактора, виртуальный файл и локальная файловая система} */
    boolean writable() {
        return file.isWritable() && document.isWritable() && Files.isWritable(file.toNioPath());
    }
}
