package dev.configpassage.idea.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;

/**
 * Снимки эталона и одного целевого файла вместе с планами доступных режимов сравнения.
 *
 * @param reference общий для всех целей снимок эталона
 * @param target снимок цели или {@code null}, если предстоит создать файл
 * @param path абсолютный путь цели
 * @param plan обычное сравнение с учётом значений цели
 * @param fields план редактирования полей новой копии, доступен только при создании файла
 * @param formatIssue причина, по которой нельзя перезаписать исходное оформление, или пустая строка
 */
public record ComparedPair(EditorSnapshot reference, EditorSnapshot target, Path path,
                           MigrationPlan plan, MigrationPlan fields, String formatIssue) {
    /**
     * Предпросмотр для выбранных в одном контуре решений.
     *
     * @param pair пара снимков, на которых рассчитан результат
     * @param preview итоговый текст и число нерешённых вопросов
     * @param changed требуется ли запись, включая создание пустого файла
     * @param issue причина запрета записи или пустая строка
     */
    public record Result(ComparedPair pair, Preview preview, boolean changed, String issue) {}

    /** Снимает буфер цели и проверяет каталог назначения нового файла до открытия диалога. */
    static ComparedPair read(EditorSnapshot reference, Path path, EnvironmentConfig.Fields settings,
                             AdditionMode mode, Runnable check) {
        String placeholder = settings.placeholder();
        EditorSnapshot target = Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ? null : EditorSnapshot.capture(path);
        if (target != null) {
            MigrationPlan plan = new MigrationPlan(reference.text(), target.text(), placeholder, mode,
                    settings.arrayRemoval(), check);
            return new ComparedPair(reference, target, path, plan, null, YamlFiles.formatIssue(target.file()));
        }

        YamlFiles.prepareParent(path);
        MigrationPlan whole = new MigrationPlan(reference.text(), "", placeholder, check);
        AdditionMode fieldMode = mode == AdditionMode.KEYS ? mode : AdditionMode.COPY;
        MigrationPlan fields = new MigrationPlan(reference.text(), null, placeholder, fieldMode, check);
        return new ComparedPair(reference, null, path, whole, fields, "");
    }

    /**
     * Рассчитывает результат без записи в редактор или на диск.
     *
     * @param byField редактировать отдельные поля новой копии
     * @param decisions подтверждённые решения для путей этого контура
     * @param reorder восстановить порядок эталона
     * @param check проверка отмены фонового расчёта
     * @return текст, необходимость записи и причина возможной блокировки
     */
    public Result preview(boolean byField, Map<String, Decision> decisions, boolean reorder, Runnable check) {
        MigrationPlan active = byField ? fields : plan;
        // Незатронутый контур с открытыми вопросами не участвует в частичной записи соседних целей.
        boolean pending = !active.changes().isEmpty() && !active.inheritsReference();
        if (decisions.isEmpty() && (pending || target != null && !active.needsMigration(reorder))) {
            String current = target == null ? "" : target.text();
            return new Result(this, new Preview(current, active.changes().size(), Map.of(), target == null), false, "");
        }
        Preview preview = active.preview(decisions, reorder, check);
        Decision root = decisions.get("$");
        if (target == null && !byField && (plan.changes().isEmpty() || root != null && root.choice() == Choice.REFERENCE)) {
            // При выборе всего файла сохраняем также заголовок и комментарии за пределами корня YAML.
            preview = new Preview(reference.text(), 0);
        }

        return checkedResult(preview);
    }

    /** Проверяет результат обоих интерфейсов по исходному снимку, включая кодировку и права на запись. */
    public Result checkedResult(Preview preview) {
        if (target == null && preview.skipped()) return new Result(this, preview, false, "");
        boolean changed = target == null || !target.text().equals(preview.text());
        String issue = target == null ? YamlFiles.creationIssue(path, reference.charset(), preview.text())
                : target.writeIssue(preview.text(), changed, formatIssue);
        return new Result(this, preview, changed, issue);
    }

    /** Проверяет, что отсутствие файла или версии его буфера и содержимого на диске ещё актуальны. */
    boolean current(Path resolved) {
        return path.equals(resolved) && (target == null ? Files.notExists(path, LinkOption.NOFOLLOW_LINKS) : target.current(path));
    }

    /** Повторяет изменяемые проверки доступа непосредственно перед записью подтверждённого результата. */
    String writeIssue(Result result) {
        if (!result.changed()) return "";
        if (target == null) {
            return YamlFiles.creationIssue(path, reference.charset(), result.preview().text());
        }
        return !target.writable() ? EditorSnapshot.READ_ONLY : "";
    }
}
