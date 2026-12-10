package dev.configpassage.core.environment;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Хранит состояние одного обхода каталогов эталона и применяет исключения до чтения поддерева. */
final class ReferenceTree extends SimpleFileVisitor<Path> {
    private final EnvironmentConfig config;
    private final Path source;
    private final Map<String, Path> targets;
    private final Runnable check;
    private final List<EnvironmentFile> files = new ArrayList<>();
    private final FileIdentities identities = new FileIdentities();

    /** Создаёт обход одного эталона. Имена целей и их корневые каталоги уже проверены. */
    ReferenceTree(EnvironmentConfig config, Path source, Map<String, Path> targets, Runnable check) {
        this.config = config;
        this.source = source;
        this.targets = targets;
        this.check = check;
    }

    /** Возвращает полный неизменяемый список пар после успешного обхода всех доступных каталогов. */
    List<EnvironmentFile> discover() throws IOException {
        Files.walkFileTree(source, this);
        files.sort(Comparator.comparing(EnvironmentFile::relativePath));
        return List.copyOf(files);
    }

    /** Пропускает исключённый каталог вместе со всеми его потомками. Сам корень всегда участвует в обходе. */
    @Override
    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
        check.run();
        String path = relative(dir);
        return !path.isEmpty() && (config.excludes(path) || config.excludes(path + "/"))
                ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
    }

    /** Добавляет обычный YAML эталона в результат, даже если ни в одном из целевых контуров файла ещё нет. */
    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
        check.run();
        String path = relative(file);
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);

        if (attrs.isRegularFile() && (name.endsWith(".yaml") || name.endsWith(".yml")) && !config.excludes(path)) {
            identities.add(file, attrs);
            files.add(new EnvironmentFile(path, file, existingTargets(path)));
        }

        return FileVisitResult.CONTINUE;
    }

    /** Сохраняет только существующие целевые файлы и проверяет, что один физический файл не выбран дважды. */
    private Map<String, Path> existingTargets(String relativePath) throws IOException {
        Map<String, Path> existing = new LinkedHashMap<>();

        for (Map.Entry<String, Path> target : targets.entrySet()) {
            check.run();
            Path file = EnvironmentPaths.checkedFile(target.getValue(), relativePath);
            if (!Files.notExists(file, NOFOLLOW_LINKS)) {
                identities.add(file, Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS));
                existing.put(target.getKey(), file);
            }
        }

        return existing;
    }

    /** Возвращает путь для масок и интерфейса с единым разделителем на Windows, macOS и Linux. */
    private String relative(Path file) {
        return source.relativize(file).toString().replace(source.getFileSystem().getSeparator(), "/");
    }
}
