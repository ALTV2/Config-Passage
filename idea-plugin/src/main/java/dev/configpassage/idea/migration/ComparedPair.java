package dev.configpassage.idea.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.yaml.YamlLayout;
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
    static ComparedPair read(EditorSnapshot reference, YamlLayout source, Path path, MigrationSession session, Runnable check) {
        EnvironmentConfig.Fields settings = session.config().fields();
        AdditionMode mode = session.additions();
        String placeholder = settings.placeholder();
        EditorSnapshot target = Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ? null : EditorSnapshot.capture(path);
        if (target != null) {
            MigrationPlan plan = new MigrationPlan(source, target.text(), placeholder, mode, settings.arrayRemoval(), check);
            return new ComparedPair(reference, target, path, plan, null, YamlFiles.formatIssue(target.file()));
        }

        YamlFiles.prepareParent(path);
        MigrationPlan whole = new MigrationPlan(source, "", placeholder, AdditionMode.BLOCKS, settings.arrayRemoval(), check);
        AdditionMode fieldMode = mode == AdditionMode.KEYS ? mode : AdditionMode.COPY;
        MigrationPlan fields = new MigrationPlan(source, null, placeholder, fieldMode, settings.arrayRemoval(), check);
        return new ComparedPair(reference, null, path, whole, fields, "");
    }

    /** {@return есть ли у отсутствующего файла самостоятельные поля, помимо самого корня} */
    public boolean canExpand() {
        return fields != null && fields.changes().stream().anyMatch(change -> !change.referencePath().equals("$"));
    }

    /** {@return исходный текст для левой стороны сравнения. Несуществующий файл показывается пустым} */
    public String original() { return target == null ? "" : target.text(); }

    /**
     * Снимок выбора для одного файла одной цели. Запрос из любого интерфейса вычисляется в фоне,
     * без обращения к изменяемому состоянию вкладок или таблицы.
     * @param pair исходные документы и планы
     * @param plan активный план с учётом режима создания и видимых существующих полей
     * @param decisions решения по добавлениям и удалениям в координатах цели
     * @param edits подтверждённые замены существующих значений по путям эталона
     */
    public record Draft(ComparedPair pair, MigrationPlan plan, Map<String, Decision> decisions, Map<String, Decision> edits) {
        /** Фиксирует обе группы правок до передачи в фоновый поток. */
        public Draft {
            decisions = Map.copyOf(decisions);
            edits = Map.copyOf(edits);
        }

        /** Пропускает ещё не начатую цель при частичной записи. Завершённый выбор проверяет перед записью. */
        public Result preview(boolean reorder, Runnable check) {
            boolean pending = !plan.changes().isEmpty() && !plan.inheritsReference();
            if (decisions.isEmpty() && edits.isEmpty() && (pending || pair.target != null && !plan.needsMigration(reorder))) {
                Preview unchanged = new Preview(pair.original(), plan.changes().size(), Map.of(), pair.target == null);
                return new Result(pair, unchanged, false, "");
            }
            // Берём весь текст, включая заголовок и комментарии вне корневого узла YAML.
            Decision root = decisions.get("$");
            boolean copy = pair.target == null && plan == pair.plan
                    && (plan.changes().isEmpty() || root != null && root.choice() == Choice.REFERENCE);
            Preview result = copy ? new Preview(pair.reference.text(), 0) : plan.preview(decisions, edits, reorder, check);
            return pair.checkedResult(result);
        }
    }

    /** Проверяет результат обоих интерфейсов по исходному снимку, включая кодировку и права на запись. */
    private Result checkedResult(Preview preview) {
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
        if (target == null) return YamlFiles.creationIssue(path, reference.charset(), result.preview().text());
        return !target.writable() ? EditorSnapshot.READ_ONLY : "";
    }
}
