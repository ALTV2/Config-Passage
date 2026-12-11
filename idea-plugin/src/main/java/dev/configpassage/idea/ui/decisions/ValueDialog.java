package dev.configpassage.idea.ui.decisions;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.util.ui.JBUI;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.idea.editor.ScriptHighlighting;
import dev.configpassage.idea.ui.support.LatestTask;
import dev.configpassage.idea.ui.support.ReferencePath;
import java.awt.BorderLayout;
import java.util.Optional;
import javax.swing.JComponent;

import static dev.configpassage.idea.ui.support.DialogControls.withSide;

/** Редактирует одно значение YAML или текст блочного литерала. */
final class ValueDialog extends DialogWrapper {
    private final Document document;
    private final Editor editor;
    private final LatestTask validation;
    private final Change change;

    /**
     * Начинает с прошлого ручного решения или значения эталона. Литерал возвращается с исходными переносами строк.
     * @param project проект для выбора подсветки и размещения редактора
     * @param change текущее добавление с исходным типом и значением
     * @param previous предыдущее решение текущей цели или null
     * @param shared применяется ли ввод ко всем целям, где этот параметр ещё ожидает решения
     * @return подтверждённое решение или пустой результат при закрытии без подтверждения
     */
    static Optional<Decision> edit(Project project, Change change, Decision previous, boolean shared) {
        String initialText = change.literalText() ? change.referenceSnippet() : change.reference();
        if (previous != null && previous.choice() == Choice.CUSTOM) initialText = previous.yaml();

        ValueDialog dialog = new ValueDialog(project, change, initialText, shared);
        if (!dialog.showAndGet()) return Optional.empty();

        String input = dialog.document.getText();
        return Optional.of(change.literalText() ? Decision.text(input) : new Decision(Choice.CUSTOM, input));
    }

    /** Выбирает подсветку по эталону, чтобы незавершённая ручная правка не меняла язык редактора. */
    private ValueDialog(Project project, Change change, String initialText, boolean shared) {
        super(project);
        this.change = change;
        validation = new LatestTask(project, getDisposable());
        setTitle(shared ? "Своё значение для нерешённых контуров" : "Своё значение");
        setOKButtonText("Подтвердить");
        setCancelButtonText("Отмена");

        EditorFactory factory = EditorFactory.getInstance();
        document = factory.createDocument(initialText);
        boolean script = change.literalText()
                && ScriptHighlighting.matches(change.referencePath(), change.referenceSnippet());
        FileType type = script ? ScriptHighlighting.fileType()
                : FileTypeManager.getInstance().getFileTypeByFileName("value.yaml");
        editor = factory.createEditor(document, project, type, false);
        Disposer.register(getDisposable(), () -> factory.releaseEditor(editor));
        editor.getComponent().setPreferredSize(JBUI.size(500, 190));
        editor.getContentComponent().getAccessibleContext()
                .setAccessibleName(script ? "Значение JavaScript" : "Значение YAML");
        editor.getSelectionModel().setSelection(0, document.getTextLength());
        init();
    }

    /** Принимает текст литерала сразу, а для обычного значения сначала проверяет синтаксис YAML в фоне. */
    @Override
    protected void doOKAction() {
        if (change.literalText()) {
            close(OK_EXIT_CODE);
            return;
        }

        String yaml = document.getText();
        setOKActionEnabled(false);
        document.setReadOnly(true);
        validation.start(check -> MigrationPlan.parseCustom(change.path(), yaml, check),
                parsed -> close(OK_EXIT_CODE), this::showError);
    }

    /** Возвращает редактор в режим ввода и оставляет проблемный текст для исправления. */
    private void showError(Throwable error) {
        setErrorText(error.getMessage(), editor.getContentComponent());
        document.setReadOnly(false);
        setOKActionEnabled(true);
        editor.getContentComponent().requestFocusInWindow();
    }

    /** {@return редактор значения с путём параметра от корня эталонного YAML} */
    @Override
    protected JComponent createCenterPanel() {
        return withSide(editor.getComponent(), BorderLayout.NORTH, new ReferencePath(change.referencePath()));
    }

    /** {@return поле, которое получает клавиатурный фокус при открытии} */
    @Override
    public JComponent getPreferredFocusedComponent() {
        return editor.getContentComponent();
    }
}
