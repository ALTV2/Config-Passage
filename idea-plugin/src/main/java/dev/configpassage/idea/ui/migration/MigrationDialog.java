package dev.configpassage.idea.ui.migration;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.migration.FileReview;
import dev.configpassage.idea.migration.MigrationQueue;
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
    private final EnvironmentConfig config;
    private final String reference;
    private final List<String> targets;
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
        this.config = config;
        this.reference = reference;
        this.targets = List.copyOf(targets);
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
    @Override
    protected JComponent createCenterPanel() {
        return view;
    }

    /** {@return ключ, по которому IDEA восстанавливает размер и положение окна} */
    @Override
    protected String getDimensionServiceKey() {
        return "ConfigPassage.Migration";
    }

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
        loader.start(check -> MigrationQueue.scan(config, reference, targets, ordered, check),
                queue -> showQueue(queue, previous), this::failed);
    }

    /** Открывает предыдущий или первый оставшийся файл. Пустую очередь заменяет сообщением о результате проверки. */
    private void showQueue(MigrationQueue queue, String previous) {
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
            FileReview loaded = FileReview.read(config, path, reference, targets, check);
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
        FileDecisions group = targets.size() > 1 ? new FileDecisions() : null;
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
                .findFirst().orElse(targets.getFirst());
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
    @Override
    protected void doOKAction() {
        if (!isOKActionEnabled() || review == null) return;

        Map<String, ComparedPair.Result> results = new LinkedHashMap<>();
        for (TargetPanel panel : view.tabs.panels()) results.put(panel.getName(), panel.result());

        try {
            Map<FileReview, Map<String, ComparedPair.Result>> batch = Map.of(review, results);
            if (FileReview.pending(batch) > 0) {
                applyPartial(batch, results);
                return;
            }
            review.apply(project, results);
        } catch (RuntimeException error) {
            review = null;
            failed(error);
            return;
        }
        advance();
    }

    /** После подтверждения перечитывает только текущий файл. Черновики остальных файлов остаются в очереди. */
    private void applyPartial(Map<FileReview, Map<String, ComparedPair.Result>> batch,
                              Map<String, ComparedPair.Result> results) {
        List<String> operations = results.entrySet().stream().filter(entry -> entry.getValue().changed())
                .map(entry -> entry.getKey() + " / " + current).toList();
        if (!ApplyChangesDialog.apply(project, batch, operations)) return;
        drafts.remove(current);
        current = null;
        selectFile();
    }

    /** Удаляет завершённый путь и его черновик; затем открывает соседний файл или итоговый экран. */
    private void advance() {
        completed.add(current);
        drafts.remove(current);
        current = null;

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
