package dev.configpassage.idea.ui.table;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.idea.ui.decisions.ValueDialog;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.ParameterRow;
import java.awt.BorderLayout;
import java.util.Optional;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/** Предупреждает о замене локальной настройки до открытия редактора. Подтверждение действует ровно один раз. */
final class ExistingValueDialog extends DialogWrapper {
    private final String location;

    /**
     * Предлагает полный текст текущей цели или последнюю ручную правку этой же ячейки.
     * @param project проект, которому принадлежат оба модальных окна
     * @param row видимая строка с именем файла и путём от корня эталона
     * @param cell выбранный контур, для которого разрешена явная замена
     * @return новая правка или пустой результат при отмене любого шага и при неизменённом тексте
     */
    static Optional<Decision> edit(Project project, ParameterRow row, DecisionCell cell) {
        String location = cell.target().name() + "  ·  " + row.file().path() + "\n" + row.key();
        if (!new ExistingValueDialog(project, location).showAndGet()) return Optional.empty();

        Change field = cell.existing().editor(ProgressManager::checkCanceled);
        Decision previous = cell.decision();
        return ValueDialog.choose(project, field, Choice.CUSTOM, previous, false)
                .filter(value -> !value.yaml().equals(field.initialText(previous)));
    }

    /** Оставляет отмену доступной через Escape. Само предупреждение никогда не меняет черновик. */
    private ExistingValueDialog(Project project, String location) {
        super(project);
        this.location = location;
        setTitle("Изменить существующее значение?");
        setOKButtonText("Изменить");
        setCancelButtonText("Отмена");
        init();
    }

    /** Показывает адрес без содержимого настройки. Длинные ключи переносятся и доступны для копирования. */
    @Override protected JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(10)));
        panel.add(new JLabel("Значение уже задано в этом контуре."), BorderLayout.NORTH);
        JTextArea address = new JTextArea(location);
        address.setColumns(40);
        address.setLineWrap(true);
        address.setEditable(false);
        address.setOpaque(false);
        panel.add(address);
        panel.add(new JLabel("Правка заменит значение целиком после «Применить изменения»."), BorderLayout.SOUTH);
        return panel;
    }
}
