package dev.configpassage.idea.ui.decisions;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import java.awt.GridLayout;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import javax.swing.JButton;
import javax.swing.JPanel;

import static dev.configpassage.idea.ui.support.DialogControls.button;

/** Кнопки в режиме «По файлам». Те же названия используются в меню таблицы. */
final class DecisionButtons extends JPanel {
    private final JPanel additions = new JPanel(new GridLayout(0, 1, 4, 2));
    private final JPanel removal = new JPanel(new GridLayout(0, 1, 4, 2));

    /** Располагает действия вертикально. Стрелки нужны только при нескольких целях. */
    DecisionButtons(String placeholder, BooleanSupplier pending, BiConsumer<Choice, Boolean> decide) {
        super(new GridLayout(1, 1));
        for (Choice choice : ChoiceText.ADDITIONS) {
            JButton local = button(ChoiceText.of(choice).action(), () -> decide.accept(choice, false));
            if (choice == Choice.PLACEHOLDER) local.setToolTipText("Записать строку «" + placeholder + "»");
            additions.add(pending == null ? local : new SharedChoiceButton(local, pending, () -> decide.accept(choice, true)));
        }
        for (Choice choice : ChoiceText.REMOVALS) {
            removal.add(button(ChoiceText.of(choice).action(), () -> decide.accept(choice, false)));
        }
    }

    /** Удаление подтверждают отдельно для каждой цели. Общие стрелки видны только для добавлений. */
    void showFor(Change change) {
        setVisible(change != null);
        if (change == null) return;
        JPanel actions = change.removal() ? removal : additions;
        if (actions.getParent() == this) return;
        removeAll();
        add(actions);
        revalidate();
        repaint();
    }
}
