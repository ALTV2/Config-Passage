package dev.configpassage.idea.migration;

import dev.configpassage.core.environment.FileIdentities;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** Исключает повторное использование одного физического файла в пределах общей команды записи. */
final class BatchPaths {
    private final FileIdentities existing = new FileIdentities();
    private final Set<Path> destinations = new HashSet<>();

    /** Сверяет жёсткие ссылки по тем же правилам, что и при поиске файлов, а новые пути резервирует без записи. */
    void add(Path path, EditorSnapshot snapshot) {
        try {
            if (snapshot == null) reserve(path);
            else existing.add(path, snapshot.disk());
        } catch (IOException error) {
            throw new IllegalStateException("Не удалось проверить различие файлов: " + path, error);
        }
    }

    /** Разрешает общие новые папки для разных файлов. Повтор имени внутри одной физической папки запрещён. */
    private void reserve(Path path) throws IOException {
        Path parent = YamlFiles.existingParent(path);
        if (parent == null) throw new IllegalStateException("Не найден каталог для нового файла: " + path);

        Path destination = parent.toRealPath().resolve(parent.relativize(path));
        if (!destinations.add(destination)) throw new IllegalStateException("Один файл выбран несколько раз: " + path);
    }
}
