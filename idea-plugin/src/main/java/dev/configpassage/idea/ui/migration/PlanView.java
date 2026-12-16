package dev.configpassage.idea.ui.migration;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestPanel;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.MessageDiffRequest;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.util.DiffUserDataKeys;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.project.Project;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.idea.ui.support.LatestTask;
import dev.configpassage.idea.ui.support.ReferencePath;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.util.function.Function;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JToggleButton;

import static dev.configpassage.idea.ui.support.DialogControls.heading;
import static dev.configpassage.idea.ui.support.DialogControls.withSide;

/** Встроенный diff IDEA для одного YAML-параметра или результата переноса. */
public final class PlanView {
    private final Project project;
    private final DiffRequestPanel panel;
    private final LatestTask branchPreview;
    private final FileType fileType;
    private final ReferencePath path = new ReferencePath(null);
    private final JToggleButton fragment = new JToggleButton("Параметр");
    private final JToggleButton full = new JToggleButton("Весь файл");

    /** Создаёт компонент только для чтения и привязывает его ресурсы к окну миграции. */
    public PlanView(Project project, Disposable parent, FileType fileType) {
        this.project = project;
        this.fileType = fileType;
        branchPreview = new LatestTask(project, parent);

        panel = DiffManager.getInstance().createRequestPanel(project, parent, null);
        panel.putContextHints(DiffUserDataKeys.FORCE_READ_ONLY, true);
        panel.putContextHints(DiffUserDataKeys.PLACE, "ConfigPassage");
        panel.putContextHints(DiffUserDataKeys.DO_NOT_IGNORE_WHITESPACES, true);
        panel.getComponent().getAccessibleContext().setAccessibleName("Сравнение YAML");
    }

    /** Возвращает встроенный diff без заголовка, если режим выбирается на панели самой таблицы. */
    public JComponent editor() {
        return panel.getComponent();
    }

    /** Собирает заголовок и diff. Переключатели запрашивают фрагмент или полный результат у вкладки. */
    public JPanel component(Runnable showFragment, Runnable showFull) {
        ButtonGroup group = new ButtonGroup();
        group.add(fragment);
        group.add(full);
        fragment.setToolTipText("Показать фрагмент для выделенной строки");
        full.setToolTipText("Сравнить весь целевой файл с результатом переноса");
        fragment.addActionListener(event -> showFragment.run());
        full.addActionListener(event -> showFull.run());

        JPanel modes = new JPanel(new GridLayout(1, 2));
        modes.add(fragment);
        modes.add(full);
        JPanel header = withSide(heading("Предпросмотр"), BorderLayout.EAST, modes);
        header.add(path, BorderLayout.SOUTH);
        return withSide(panel.getComponent(), BorderLayout.NORTH, header);
    }

    /** {@return показывает ли пользователь весь файл при текущем выборе} */
    public boolean fullFile() {
        return full.isSelected();
    }

    /** Показывает путь выбранного фрагмента. При переходе на весь файл скрывает строку пути. */
    public void selectMode(Change change, boolean hasSelection) {
        (change == null ? full : fragment).setSelected(true);
        fragment.setEnabled(hasSelection);
        boolean removal = change != null && change.removal();
        String address = change == null ? null : change.referencePath();
        path.showPath(removal ? change.path() : address, removal);
    }

    /** Подпись отличает предварительную подстановку эталона от принятого решения в обоих режимах. */
    public void showParameter(MigrationPlan plan, Change change, Decision decision, boolean reorder, String before) {
        String after = "Будет записано";
        if (decision == null && !plan.inheritsReference()) after = "Если взять из эталона";
        if (decision != null && decision.choice() == Choice.SKIP) after = "Добавление пропущено";
        if (change.removal()) {
            after = decision == null ? "Если удалить · в эталоне отсутствует"
                    : decision.choice() == Choice.KEEP ? "Оставить без изменений" : "Будет удалено";
        }
        showChange(check -> plan.previewChange(change.path(), decision, reorder, check), before, after);
    }

    /** Показывает одну ветку от корня в обоих редакторах, чтобы IDEA подсветила изменение внутри неё. */
    public void showChange(Function<Runnable, ChangeDiff> compute, String beforeTitle, String afterTitle) {
        message("Подготовка предпросмотра…");
        branchPreview.start(compute, diff -> panel.setRequest(new SimpleDiffRequest("Параметр",
                content(diff.before()), content(diff.after()), beforeTitle, afterTitle)),
                error -> message(error.getMessage()));
    }

    /** Показывает исходный текст цели рядом с полным результатом текущего набора решений. */
    public void showResult(String original, String result) {
        branchPreview.cancel();
        panel.setRequest(new SimpleDiffRequest("Перенос YAML", content(original),
                content(result), "Текущая цель", "Результат"));
    }

    /** {@return текст для просмотра с типом исходного файла и подсветкой IDEA} */
    private DocumentContent content(String text) {
        return DiffContentFactory.getInstance().create(project, text, fileType);
    }

    /** Заменяет устаревшие различия сообщением при смене выбора, во время расчёта или при ошибке. */
    public void message(String text) {
        branchPreview.cancel();
        panel.setRequest(new MessageDiffRequest(text));
    }
}
