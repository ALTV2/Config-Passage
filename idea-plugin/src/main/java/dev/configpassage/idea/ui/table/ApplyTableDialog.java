package dev.configpassage.idea.ui.table;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import static dev.configpassage.idea.ui.support.DialogControls.heading;

/** Последняя проверка списка реальных записей. Закрытие окна сохраняет заполненную таблицу. */
final class ApplyTableDialog extends DialogWrapper {
    private final List<String> operations;

    /** Показывает все затрагиваемые пути один раз перед общей командой Undo. */
    ApplyTableDialog(Project project, List<String> operations) {
        super(project);
        this.operations = operations;
        setTitle("Подтвердите миграцию");
        setOKButtonText("Применить");
        setCancelButtonText("Отмена");
        init();
    }

    /** Поясняет область действия общей кнопки при активных фильтрах и способ отмены. */
    @Override protected JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(10)));
        panel.add(heading("Файлов к записи: " + operations.size() + "  ·  включая скрытые фильтром"), BorderLayout.NORTH);
        JTextArea paths = new JTextArea(String.join("\n", operations), Math.clamp(operations.size(), 4, 16), 54);
        paths.setEditable(false);
        paths.setCaretPosition(0);
        paths.getAccessibleContext().setAccessibleName("Файлы к записи");
        panel.add(new JScrollPane(paths));
        panel.add(new JLabel("Отменить всю миграцию можно одной командой Undo в IDEA."), BorderLayout.SOUTH);
        return panel;
    }
}
