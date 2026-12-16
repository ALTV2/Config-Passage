package dev.configpassage.idea.ui.migration;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import dev.configpassage.idea.migration.ComparedPair.Result;
import dev.configpassage.idea.migration.FileReview;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import static dev.configpassage.idea.ui.support.DialogControls.heading;

/** Единое подтверждение полной таблицы и частичной записи из любого интерфейса. */
public final class ApplyChangesDialog extends DialogWrapper {
    private final List<String> operations;
    private final int pending;

    /** Показывает тот же снимок, который будет записан. При отмене ни файлы, ни черновики не меняются. */
    public static boolean apply(Project project, Map<FileReview, Map<String, Result>> batch, List<String> operations) {
        int pending = FileReview.pending(batch);
        if (!new ApplyChangesDialog(project, operations, pending).showAndGet()) return false;
        FileReview.applyAll(project, batch, pending);
        return true;
    }

    /** Показывает все затрагиваемые пути один раз перед общей командой Undo. */
    private ApplyChangesDialog(Project project, List<String> operations, int pending) {
        super(project);
        this.operations = operations;
        this.pending = pending;
        setTitle(pending == 0 ? "Подтвердите миграцию" : "Применить изменения частично?");
        setOKButtonText(pending == 0 ? "Применить" : "Принять");
        setCancelButtonText("Отмена");
        init();
    }

    /** Поясняет область действия общей кнопки при активных фильтрах и способ отмены. */
    @Override protected JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(10)));
        String title = "Файлов к записи: " + operations.size();
        if (pending == 0) title += "  ·  включая скрытые фильтром";
        else title = "<html>Осталось нерешённых вопросов: " + pending + ". " + title + ".<br>"
                + "Запишутся выбранные и автоматические изменения.<br>"
                + "Если вопрос остался открытым, новое значение не добавится, а элемент массива сохранится.<br>"
                + "Продолжить можно при следующей миграции.</html>";
        panel.add(heading(title), BorderLayout.NORTH);
        JTextArea paths = new JTextArea(String.join("\n", operations), Math.clamp(operations.size(), 4, 16), 54);
        paths.setEditable(false);
        paths.setCaretPosition(0);
        paths.getAccessibleContext().setAccessibleName("Файлы к записи");
        panel.add(new JScrollPane(paths));
        panel.add(new JLabel("Отменить всю миграцию можно одной командой Undo в IDEA."), BorderLayout.SOUTH);
        return panel;
    }
}
