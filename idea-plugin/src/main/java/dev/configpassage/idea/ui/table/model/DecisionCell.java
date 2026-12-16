package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.migration.ExistingValue;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import java.util.Map;

/**
 * Ячейка одного контура. Допустимое действие определяется типом данных, а не текстом на экране.
 * @param target черновик файла в выбранном контуре
 * @param change добавление, элемент на удаление или поле создаваемой копии
 * @param existing существующее значение, для которого нужен отдельный запрос подтверждения
 * @param readOnly подпись операции или причина отсутствия редактируемого значения
 * @param owner родительская ветка, определяющая значение ячейки целиком
 */
public record DecisionCell(TargetDecisions target, Change change, ExistingValue existing, String readOnly,
                           DecisionCell owner) {
    /** {@return фактический источник значения, включая подтверждённую замену родительской ветки} */
    public DecisionCell governing() {
        return owner == null ? this : owner;
    }

    /** {@return адрес решения по родительской строке или null, если переход не нужен} */
    public String ownerKey() {
        if (owner == null) return null;
        return owner.existing == null ? owner.change.referencePath() : owner.existing.path();
    }

    /** {@return явное решение этой цели или null, если решение не принималось} */
    public Decision decision() {
        if (existing != null) return target.edits().get(existing.path());
        return change == null ? null : target.decisions().get(change.path());
    }

    /** Переопределённая ветка определяет результат для всех вложенных строк только в своём контуре. */
    boolean coversChildren() {
        return change != null || existing != null && decision() != null;
    }

    /** {@return предлагает ли эта ячейка подтвердить удаление элемента целевого списка} */
    public boolean removal() {
        return change != null && change.removal();
    }

    /** {@return нужно ли явное решение, чтобы подготовить эту цель к записи} */
    public boolean pending() {
        return change != null && !target.plan().inheritsReference() && decision() == null;
    }

    /** Подставляет текст для ввода и отображения, отличая содержимое литерала от значения YAML. */
    public String value() {
        if (owner != null) return ownerKey().equals("$") ? "Файл целиком" : "В составе " + ownerKey();
        Decision chosen = decision();
        if (existing != null) return chosen == null ? existing.summary() : chosen.yaml();
        if (change == null) return readOnly;
        if (chosen == null) return removal() || target.plan().inheritsReference() ? change.valueText() : "Выбрать…";
        return switch (chosen.choice()) {
            case REFERENCE, KEEP, DELETE -> change.valueText();
            case CUSTOM -> chosen.yaml();
            case PLACEHOLDER -> target.plan().placeholder();
            case SKIP -> "Пропущено";
        };
    }

    /** {@return короткое пояснение к значению без зависимости от выбранной цветовой темы} */
    public String caption() {
        if (existing != null) return decision() == null ? "Текущее значение · изменение с подтверждением" : "Изменено вручную";
        if (change == null && owner == null) return readOnly;
        // Переход использует индекс эталона, а само решение привязано к исходному индексу цели.
        Decision chosen = governing().decision();
        if (chosen == null && owner != null) return "Нужен выбор";
        if (chosen == null && removal()) return "Удалить из списка?";
        if (chosen == null) return target.plan().inheritsReference() ? "Копия эталона" : "Новое значение";
        return switch (chosen.choice()) {
            case REFERENCE -> "Из эталона";
            case CUSTOM -> "Своё значение";
            case PLACEHOLDER -> "Заглушка";
            case SKIP -> "Не добавлять";
            case KEEP -> "Оставить";
            case DELETE -> "Будет удалено";
        };
    }

    /** {@return подходит ли значение для однострочного редактирования непосредственно в таблице} */
    public boolean inline() {
        if (change == null || removal() || change.literalText() || change.referencePath().equals("$")) return false;
        String text = initialText();
        return text.length() <= 1024 && !text.contains("\n") && !text.contains("\r");
    }

    /** Начинает редактирование с эталона или с прошлого ручного ввода по этому пути. */
    public String initialText() {
        return change.initialText(decision());
    }

    /** При сбросе новой копии восстанавливает наследование, у обычного поля возвращает статус ожидания. */
    void choose(Decision decision) {
        if (existing == null && change == null) return;
        String path = existing == null ? change.path() : existing.path();
        Map<String, Decision> values = existing == null ? target.decisions() : target.edits();
        if (decision == null) values.remove(path);
        else values.put(path, decision);
    }
}
