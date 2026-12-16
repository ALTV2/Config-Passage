package dev.configpassage.idea.ui.decisions;

import dev.configpassage.core.enums.Choice;
import java.util.List;
import java.util.Map;

/**
 * Общие названия решений для двух интерфейсов. Подписи создаются один раз на весь плагин.
 * @param action команда кнопки и пункта меню
 * @param caption состояние ячейки таблицы
 * @param status краткая пометка в списке параметров файла
 */
public record ChoiceText(String action, String caption, String status) {
    /** Порядок команд одинаков в меню таблицы и на панели файла. */
    public static final List<Choice> ADDITIONS = List.of(Choice.REFERENCE, Choice.CUSTOM, Choice.PLACEHOLDER, Choice.SKIP);
    public static final List<Choice> REMOVALS = List.of(Choice.KEEP, Choice.DELETE);

    private static final Map<Choice, ChoiceText> LABELS = Map.of(
            Choice.REFERENCE, new ChoiceText("Взять из эталона", "Из эталона", "из эталона"),
            Choice.CUSTOM, new ChoiceText("Ввести своё…", "Своё значение", "своё"),
            Choice.PLACEHOLDER, new ChoiceText("Вставить заглушку", "Заглушка", "заглушка"),
            Choice.SKIP, new ChoiceText("Не добавлять", "Не добавлять", "пропущено"),
            Choice.KEEP, new ChoiceText("Оставить", "Оставить", "оставить"),
            Choice.DELETE, new ChoiceText("Удалить", "Будет удалено", "удалить"));

    /** {@return подписи выбранного действия без привязки к конкретному окну или контуру} */
    public static ChoiceText of(Choice choice) { return LABELS.get(choice); }
}
