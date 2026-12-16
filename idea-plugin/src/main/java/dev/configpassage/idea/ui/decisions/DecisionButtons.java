package dev.configpassage.idea.ui.decisions;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import java.awt.GridLayout;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import javax.swing.JButton;
import javax.swing.JPanel;

import static dev.configpassage.idea.ui.support.DialogControls.button;

/** Кнопки в режиме «По файлам». Те же названия используются в меню таблицы. */
public final class DecisionButtons extends JPanel {
    /** Порядок решений одинаков в меню ячейки и на панели отдельного файла. */
    public static final List<Choice> CHOICES = List.of(Choice.REFERENCE, Choice.CUSTOM, Choice.PLACEHOLDER, Choice.SKIP);
    public static final List<Choice> REMOVAL = List.of(Choice.KEEP, Choice.DELETE);
    private final JPanel additions = new JPanel(new GridLayout(0, 1, 4, 2));
    private final JPanel removal = new JPanel(new GridLayout(0, 1, 4, 2));
    private final BooleanSupplier pending;
    private final BiConsumer<Choice, Boolean> decide;

    /** Располагает действия вертикально. Стрелки нужны только при нескольких целях. */
    DecisionButtons(String placeholder, BooleanSupplier pending, BiConsumer<Choice, Boolean> decide) {
        super(new GridLayout(1, 1));
        this.pending = pending;
        this.decide = decide;
        for (Choice choice : CHOICES) {
            JButton button = addChoice(label(choice), choice);
            if (choice == Choice.PLACEHOLDER) button.setToolTipText("Записать строку «" + placeholder + "»");
        }
        for (Choice choice : REMOVAL) removal.add(button(label(choice), () -> decide.accept(choice, false)));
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

    /** Подписи контекстного меню совпадают с названиями команд обоих интерфейсов. */
    public static String label(Choice choice) {
        return switch (choice) {
            case REFERENCE -> "Взять из эталона";
            case CUSTOM -> "Ввести своё…";
            case PLACEHOLDER -> "Вставить заглушку";
            case SKIP -> "Не добавлять";
            case KEEP -> "Оставить";
            case DELETE -> "Удалить";
        };
    }

    /** Основная кнопка работает с текущим контуром, стрелка — с незаполненными целями этой строки. */
    private JButton addChoice(String label, Choice choice) {
        JButton local = button(label, () -> decide.accept(choice, false));
        additions.add(pending == null ? local : new SharedChoiceButton(local, pending, () -> decide.accept(choice, true)));
        return local;
    }
}
