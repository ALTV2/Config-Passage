package dev.configpassage.core.environment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Удостоверяется, что разные позиции плана ссылаются на разные физические файлы. */
public final class FileIdentities {
    private final Map<Object, Path> byFileKey = new HashMap<>();
    private final Map<Long, List<Path>> bySize = new HashMap<>();

    /** Использует идентификатор файла, когда файловая система его возвращает, иначе сравнивает пути по размерной группе. */
    public void add(Path path, BasicFileAttributes attrs) throws IOException {
        Path previous = attrs.fileKey() == null
                ? findSameFile(path, attrs.size()) : byFileKey.putIfAbsent(attrs.fileKey(), path);
        if (previous != null)
            throw new IllegalArgumentException("Два пути указывают на один файл: " + previous + " и " + path);
    }

    /** Возвращает уже встреченный путь к тому же файлу или регистрирует новый. Работает и без Unix-атрибутов. */
    private Path findSameFile(Path path, long size) throws IOException {
        List<Path> candidates = bySize.computeIfAbsent(size, ignored -> new ArrayList<>());

        for (Path candidate : candidates) {
            if (Files.isSameFile(candidate, path)) return candidate;
        }
        candidates.add(path);
        return null;
    }
}
