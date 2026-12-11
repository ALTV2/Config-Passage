package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;

/**
 * Значение одного параметра в конкретном контуре. Команды доступны только при наличии собственного изменения.
 * Текст существующего поля может совпасть с подписью команды или заглушкой, поэтому статус по нему не определяем.
 *
 * @param target черновик файла в выбранном контуре
 * @param change собственное добавление или переопределяемое поле копии, иначе null
 * @param readOnly подпись автоматической операции или значение уже существующего узла
 * @param owner добавляемая родительская ветка, которая определяет значение этой ячейки, либо null
 */
public record DecisionCell(TargetDecisions target, Change change, String readOnly, Change owner) {
    /** {@return изменение, которое следует показать при выборе ячейки, включая решение по предку} */
    public Change governingChange() {
        return owner == null ? change : owner;
    }

    /** {@return решение по добавляемой ветке в координатах именно этой цели} */
    public Decision governingDecision() {
        Change affected = governingChange();
        return affected == null ? null : target.decisions().get(affected.path());
    }

    /** {@return ключ управляющей строки в эталоне или null, если переход к родителю не нужен} */
    public String ownerKey() {
        return owner == null ? null : owner.referencePath();
    }

    /** {@return явное решение этой цели или null, если решение не принималось} */
    public Decision decision() {
        return change == null ? null : target.decisions().get(change.path());
    }

    /** {@return нужно ли явное решение, чтобы подготовить эту цель к записи} */
    public boolean pending() {
        return change != null && !target.byField() && decision() == null;
    }

    /** Подставляет текст для ввода и отображения, отличая содержимое литерала от значения YAML. */
    public String value() {
        if (owner != null) return ownerKey().equals("$") ? "Файл целиком" : "В составе " + ownerKey();
        if (change == null) return readOnly;
        Decision chosen = decision();
        if (chosen == null) return target.byField() ? change.valueText() : "Выбрать…";
        return switch (chosen.choice()) {
            case REFERENCE -> change.valueText();
            case CUSTOM -> chosen.yaml();
            case PLACEHOLDER -> target.plan().placeholder();
        };
    }

    /** {@return короткое пояснение к значению без зависимости от выбранной цветовой темы} */
    public String caption() {
        if (change == null && owner == null) return "Текущее значение";
        // Переход использует индекс эталона, а само решение привязано к исходному индексу цели.
        Decision chosen = governingDecision();
        if (chosen == null && owner != null) return "Нужен выбор";
        if (chosen == null) return target.byField() ? "Копия эталона" : "Новое значение";
        return switch (chosen.choice()) {
            case REFERENCE -> "Из эталона";
            case CUSTOM -> "Своё значение";
            case PLACEHOLDER -> "Заглушка";
        };
    }

    /** {@return подходит ли значение для однострочного редактирования непосредственно в таблице} */
    public boolean inline() {
        if (change == null || change.literalText() || change.referencePath().equals("$")) return false;
        String text = initialText();
        return text.length() <= 1024 && !text.contains("\n") && !text.contains("\r");
    }

    /** Начинает редактирование с эталона или с прошлого ручного ввода по этому пути. */
    public String initialText() {
        return change.initialText(decision());
    }

    /** При сбросе новой копии восстанавливает наследование, у обычного поля возвращает статус ожидания. */
    void choose(Decision decision) {
        if (decision == null) target.decisions().remove(change.path());
        else target.decisions().put(change.path(), decision);
    }
}
