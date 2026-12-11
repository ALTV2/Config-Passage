package dev.configpassage.idea.migration;

import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Журнал одной команды записи. Хранит исходные буферы и созданные этой командой файлы и папки для отката. */
final class TargetWrites {
    private final List<EditorSnapshot> edited = new ArrayList<>();
    private final List<VirtualFile> created = new ArrayList<>();

    /** Записывает подготовленные изменения. Ошибка в любом сервисе отменяет всю выполненную часть команды. */
    void applyAll(List<ComparedPair.Result> updates) {
        for (ComparedPair.Result result : updates) {
            try {
                apply(result.pair(), result.preview().text());
            } catch (IOException | RuntimeException error) {
                int previous = error.getSuppressed().length;
                rollback(error);
                String warning = error.getSuppressed().length == previous ? "" : ". Не все изменения удалось отменить";
                throw new IllegalStateException("Не удалось применить " + result.pair().path()
                        + ": " + error.getMessage() + warning, error);
            }
        }
    }

    /** Запоминает прежнее состояние цели перед первым изменением её текста или каталога. */
    private void apply(ComparedPair pair, String text) throws IOException {
        EditorSnapshot target = pair.target();
        if (target == null) {
            createFile(pair, text);
        } else {
            edited.add(target);
            target.document().setText(text);
        }
    }

    /** Создаёт локальный файл и переносит из эталона кодировку, BOM и соглашение об окончаниях строк. */
    private void createFile(ComparedPair pair, String text) throws IOException {
        Path path = pair.path();
        VirtualFile parent = prepareDirectory(path);
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(path.toString());
        }

        VirtualFile file = parent.createChildData(this, path.getFileName().toString());
        created.add(file);
        VirtualFile source = pair.reference().file();
        file.setCharset(pair.reference().charset());
        file.setBOM(source.getBOM());

        String separator = source.getDetectedLineSeparator();
        VfsUtil.saveText(file, separator == null || separator.equals("\n") ? text : text.replace("\n", separator));
    }

    /** Находит в VFS ближайшую существующую папку и создаёт только недостающие уровни сверху вниз. */
    private VirtualFile prepareDirectory(Path file) throws IOException {
        Path existing = YamlFiles.existingParent(file);
        VirtualFile directory = existing == null ? null : LocalFileSystem.getInstance().findFileByNioFile(existing);
        if (directory == null || !directory.isDirectory()) {
            throw new NoSuchFileException(file.getParent().toString());
        }
        if (!existing.equals(file.getParent())) {
            for (Path name : existing.relativize(file.getParent())) {
                directory = directory.createChildDirectory(this, name.toString());
                created.add(directory);
            }
        }
        return directory;
    }

    /** Возвращает старые тексты и удаляет созданные узлы снизу вверх. Ошибки отката дополняют исходное исключение. */
    private void rollback(Throwable failure) {
        for (EditorSnapshot snapshot : edited.reversed()) {
            try {
                if (!snapshot.document().getText().equals(snapshot.text())) {
                    snapshot.document().setText(snapshot.text());
                }
            } catch (RuntimeException ex) {
                failure.addSuppressed(ex);
            }
        }

        for (VirtualFile file : created.reversed()) {
            try {
                if (file.isValid() && (!file.isDirectory() || empty(file.toNioPath()))) {
                    file.delete(this);
                }
            } catch (IOException | RuntimeException ex) {
                failure.addSuppressed(ex);
            }
        }
    }

    /** Проверяет фактическое содержимое каталога перед удалением, чтобы сохранить появившиеся извне файлы. */
    private static boolean empty(Path dir) throws IOException {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            return !entries.iterator().hasNext();
        }
    }
}
