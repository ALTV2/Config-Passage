package dev.configpassage.idea.ui.migration;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.migration.FileReview;
import dev.configpassage.idea.migration.MigrationSession;
import dev.configpassage.idea.migration.PreparedBatch;
import dev.configpassage.idea.ui.decisions.FileDecisions;
import dev.configpassage.idea.ui.support.DialogControls;
import dev.configpassage.idea.ui.support.LatestTask;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.swing.JComponent;

/** Ведёт очередь относительных путей и записывает один файл сразу во все выбранные контуры. */
public final class MigrationDialog extends DialogWrapper {
    /** Сохраняет активный контур и независимые решения его соседей при переключении между файлами. */
    private record FileDraft(String active, Map<String, TargetPanel.Draft> choices) {}

    private final Project project;
    private final MigrationSession session;
    private final LatestTask loader;
    private final MigrationView view;
    private final Map<String, FileDraft> drafts = new HashMap<>();
    private final Set<String> completed = new HashSet<>();

    private Disposable fileLifetime;
    private FileReview review;
    private String current;

    /**
     * Открывает очередь миграции из выбранных корней. Первое сканирование начинается после появления окна.
     * @param project проект IDEA, которому принадлежат документы и команда отмены
     * @param config проверенные пути контуров, исключения и текст заглушки
     * @param reference имя контура с эталонной структурой
     * @param targets имена целевых контуров в порядке их отображения
     */
    public MigrationDialog(Project project, EnvironmentConfig config, String reference, List<String> targets) {
        super(project);
        this.project = project;
        session = new MigrationSession(config, reference, targets, AdditionMode.BLOCKS);
        loader = new LatestTask(project, getDisposable());

        setTitle("Config Propagation · миграция");
        setCancelButtonText("Закрыть");
        setOKButtonText("Применить файл");
        view = new MigrationView(reference, targets.size());
        view.files.onSelection(this::selectFile);
        view.reorder.addActionListener(event -> scan());
        view.tabs.addChangeListener(event -> updateStatus());
        init();
        view.sizeButton.preferTitleBar(this);

        DialogControls.onOpen(getWindow(), this::scan);
    }

    /** {@return рабочая область с очередью файлов, вкладками контуров и предпросмотром} */
    @Override protected JComponent createCenterPanel() { return view; }

    /** {@return ключ, по которому IDEA восстанавливает размер и положение окна} */
    @Override protected String getDimensionServiceKey() { return "ConfigPassage.Migration"; }

    /** Сохраняет текущий выбор и пересчитывает очередь в фоне с учётом флажка порядка. */
    private void scan() {
        if (current == null && view.files.getItemCount() == 0) completed.clear();
        String previous = current;
        saveDraft();
        clearPage();
        current = null;

        view.files.setEnabled(false);
        view.reorder.setEnabled(false);
        view.message("Проверка YAML-файлов…", true);
        boolean ordered = view.reorder.isSelected();
        loader.start(check -> session.queue(ordered, check),
                queue -> showQueue(queue, previous), this::failed);
    }

    /** Открывает предыдущий или первый оставшийся файл. Пустую очередь заменяет сообщением о результате проверки. */
    private void showQueue(MigrationSession.Queue queue, String previous) {
        completed.removeAll(queue.paths());
        view.files.replace(queue.paths(), previous);
        view.progress(completed.size(), queue.paths().size());
        view.reorder.setEnabled(true);

        if (queue.paths().isEmpty()) {
            empty(queue.emptyReference() ? "В эталоне нет YAML-файлов с учётом исключений" : "Все контуры актуальны");
        } else {
            selectFile();
        }
    }

    /** Запоминает активную вкладку, режим создания и явные решения до освобождения текущих панелей. */
    private void saveDraft() {
        if (current == null || view.tabs.getTabCount() == 0) return;
        Map<String, TargetPanel.Draft> saved = new HashMap<>();
        for (TargetPanel panel : view.tabs.panels()) {
            TargetPanel.Draft draft = panel.draft();
            if (!draft.empty()) saved.put(panel.getName(), draft);
        }
        drafts.put(current, new FileDraft(view.tabs.getSelectedComponent().getName(), saved));
    }

    /** Перечитывает эталон и цели для выбранного пути. Если изменения уже исчезли, обновляет очередь. */
    private void selectFile() {
        saveDraft();
        clearPage();
        current = (String) view.files.getSelectedItem();
        if (current == null) return;

        String path = current;
        view.files.setToolTipText(path);
        view.message("Чтение · " + path, true);
        boolean ordered = view.reorder.isSelected();
        loader.start(check -> {
            FileReview loaded = new FileReview(session, path, check);
            return loaded.needsMigration(ordered) ? loaded : null;
        }, loaded -> {
            if (loaded == null) scan();
            else display(loaded);
        }, this::failed);
    }

    /** Отменяет чтение, снимает вкладки и освобождает редакторы diff до открытия следующего пути. */
    private void clearPage() {
        loader.cancel();
        review = null;
        view.tabs.removeAll();
        if (fileLifetime != null) Disposer.dispose(fileLifetime);
        fileLifetime = null;
        setOKActionEnabled(false);
        getButton(getOKAction()).setVisible(false);
    }

    /** Восстанавливает черновики после создания всех вкладок, чтобы общие решения сразу видели соседние контуры. */
    private void display(FileReview loaded) {
        fileLifetime = Disposer.newDisposable();
        Disposer.register(getDisposable(), fileLifetime);
        FileDecisions group = session.targets().size() > 1 ? new FileDecisions() : null;
        loaded.pairs().forEach((name, pair) -> view.tabs.addTarget(name,
                new TargetPanel(project, fileLifetime, pair, view.reorder::isSelected, this::updateStatus, group)));

        FileDraft saved = drafts.get(current);
        view.tabs.select(saved == null ? initialTarget(loaded) : saved.active());
        for (TargetPanel panel : view.tabs.panels()) {
            panel.open(saved == null ? null : saved.choices().get(panel.getName()));
        }

        review = loaded;
        getButton(getOKAction()).setVisible(true);
        updateStatus();
    }

    /** {@return первый контур с ручными решениями или первая цель, если файл меняется только автоматически} */
    private String initialTarget(FileReview loaded) {
        return loaded.pairs().entrySet().stream()
                .filter(entry -> !entry.getValue().plan().changes().isEmpty())
                .map(Map.Entry::getKey)
                .findFirst().orElse(session.targets().getFirst());
    }

    /** Обновляет подписи вкладок, доступность общей записи и переход к следующему нерешённому контуру. */
    private void updateStatus() {
        if (review == null) return;

        List<TargetPanel> panels = view.tabs.panels();
        panels.forEach(view.tabs::refreshTitle);
        ReviewStatus status = ReviewStatus.of(panels);
        setOKActionEnabled(status.ready());
        setOKButtonText(status.button());

        TargetPanel next = view.tabs.nextPending();
        view.review(status.message(), next == null ? null : next.getName());
    }

    /** Убирает действие записи и переводит фокус на кнопку закрытия после завершения очереди. */
    private void empty(String text) {
        view.files.setToolTipText(null);
        getButton(getOKAction()).setVisible(false);
        view.message(text, false);
        getButton(getCancelAction()).requestFocusInWindow();
    }

    /** Отображает причину ошибки без записи целей. Флажок порядка позволяет повторить сравнение. */
    private void failed(Throwable error) {
        setOKActionEnabled(false);
        view.files.setEnabled(current != null);
        view.reorder.setEnabled(true);
        getButton(getOKAction()).setVisible(false);
        view.message(Objects.toString(error.getMessage(), "Не удалось обработать файл"), false);
    }

    /** Записывает актуальные результаты всех вкладок одной командой Undo. При ошибке путь остаётся в очереди. */
    @Override protected void doOKAction() {
        if (!isOKActionEnabled() || review == null) return;

        Map<String, ComparedPair.Result> results = new LinkedHashMap<>();
        for (TargetPanel panel : view.tabs.panels()) results.put(panel.getName(), panel.result());

        PreparedBatch batch = PreparedBatch.single(review, results);
        boolean partial = batch.pending() > 0;
        try {
            if (!partial) batch.apply(project, 0);
            else if (!ApplyChangesDialog.apply(project, batch)) return;
        } catch (RuntimeException error) {
            review = null;
            failed(error);
            return;
        }
        advance(partial);
    }

    /** После частичной записи перечитывает текущий файл, после полной переходит к следующему. */
    private void advance(boolean partial) {
        drafts.remove(current);
        if (!partial) completed.add(current);
        current = null;
        if (partial) {
            selectFile();
            return;
        }
        view.files.advance();
        view.progress(completed.size(), view.files.getItemCount());
        if (view.files.getItemCount() == 0) {
            clearPage();
            empty("Миграция завершена");
        } else {
            selectFile();
        }
    }
}
