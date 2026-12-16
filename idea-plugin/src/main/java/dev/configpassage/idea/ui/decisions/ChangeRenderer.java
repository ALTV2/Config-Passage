package dev.configpassage.idea.ui.decisions;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import java.awt.Component;
import java.util.Map;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JList;

/** Показывает путь параметра и выбранное решение в стандартном оформлении списка IDEA. */
final class ChangeRenderer extends DefaultListCellRenderer {
    private final String placeholder;
    private final Map<String, Decision> decisions;

    /** Читает решения при перерисовке, сохраняя стандартные шрифт и цвета списка IDEA. */
    ChangeRenderer(Map<String, Decision> decisions, String placeholder) {
        this.placeholder = placeholder;
        this.decisions = decisions;
        putClientProperty("html.disable", Boolean.TRUE);
    }

    /** Формирует видимую подпись строки и её описание для подсказки и экранного диктора. */
    @Override
    public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                            boolean selected, boolean focus) {
        Change change = (Change) value;
        Decision decision = decisions.get(change.path());
        String reason = change.removal() ? "  ·  нет в эталоне" : "";
        String label = change.displayPath() + (decision == null ? reason : "  ·  " + status(decision.choice()));
        super.getListCellRendererComponent(list, label, index, selected, focus);
        setToolTipText((change.removal() ? "Только в цели · " : "Только в эталоне · ") + label);
        getAccessibleContext().setAccessibleName(getToolTipText());
        return this;
    }

    /** В списке файлов для заглушки показывается её фактический текст из настроек проекта. */
    private String status(Choice choice) {
        return choice == Choice.PLACEHOLDER ? placeholder : ChoiceText.of(choice).status();
    }
}
