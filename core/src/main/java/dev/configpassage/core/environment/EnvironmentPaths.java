package dev.configpassage.core.environment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Проверяет расположение файлов и корней одним способом при поиске и непосредственно перед записью. */
final class EnvironmentPaths {
    /** Проверки работают с переданной файловой системой и не хранят состояние. */
    private EnvironmentPaths() {}

    /** Запрещает общий корень и вложенные друг в друга каталоги контуров. */
    static void requireSeparate(Map<String, Path> roots, String name, Path path) {
        roots.forEach((other, existing) -> {
            if (existing.startsWith(path) || path.startsWith(existing))
                throw new IllegalArgumentException("Пересекаются каталоги контуров «" + other + "» и «" + name + "»");
        });
    }

    /** Отсутствующие каталоги разрешены; существующие компоненты должны быть обычными каталогами и конечным файлом. */
    static Path checkedFile(Path root, String relativePath) throws IOException {
        Path relative = relativeToRoot(root, relativePath);
        Path file = root.resolve(relative);
        Path current = root;

        for (Path part : relative) {
            current = current.resolve(part);
            BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(current, BasicFileAttributes.class, NOFOLLOW_LINKS);
            } catch (NoSuchFileException missing) {
                return file;
            }
            if (current.equals(file) ? !attrs.isRegularFile() : !attrs.isDirectory())
                throw new IllegalArgumentException("Недопустимый тип файла или ссылка: " + current);
        }

        requireSingleLink(file);
        return file;
    }

    /** На Unix исключает запись через жёсткую ссылку на файл, который может находиться вне выборки. */
    private static void requireSingleLink(Path file) throws IOException {
        if (file.getFileSystem().supportedFileAttributeViews().contains("unix")
                && ((Number) Files.getAttribute(file, "unix:nlink", NOFOLLOW_LINKS)).intValue() > 1)
            throw new IllegalArgumentException("Целевой файл имеет несколько жёстких ссылок: " + file);
    }

    /** Разбирает имя по правилам файловой системы контура. На Windows запрещает также пути от диска
     * и от корня текущего тома: оба могут выйти из выбранного каталога, даже если isAbsolute() даёт false. */
    private static Path relativeToRoot(Path root, String relativePath) {
        Path relative = root.getFileSystem().getPath(relativePath);
        if (relativePath.isBlank() || relative.getRoot() != null || !relative.normalize().equals(relative) || relative.startsWith(".."))
            throw new IllegalArgumentException("Недопустимый относительный путь: " + relativePath);
        return relative;
    }
}
