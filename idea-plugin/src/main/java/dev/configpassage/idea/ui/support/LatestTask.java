package dev.configpassage.idea.ui.support;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.SwingWorker;

/** Вычисляет результат в фоне и передаёт в поток Swing только результат последнего запроса. */
public final class LatestTask {
    private final Project project;
    private SwingWorker<?, Void> activeWorker;
    private EmptyProgressIndicator progress;

    /**
     * Связывает задачу с жизненным циклом окна и проекта.
     * @param project проект, закрытие которого прекращает доставку результата
     * @param owner владелец, при освобождении которого отменяется текущий запрос
     */
    public LatestTask(Project project, Disposable owner) {
        this.project = project;
        Disposer.register(owner, this::cancel);
    }

    /**
     * В потоке Swing заменяет текущую задачу. Её обработчики выполняются, пока запрос актуален.
     * @param <T> тип результата этого запроса
     * @param compute фоновая функция, периодически вызывающая переданную проверку отмены
     * @param success обработчик успешного результата в потоке интерфейса
     * @param failure обработчик причины ошибки вычисления в том же потоке
     */
    public <T> void start(Function<Runnable, T> compute, Consumer<T> success, Consumer<Throwable> failure) {
        cancel();
        // Для нового файла VFS передаёт события в EDT с модальностью фонового индикатора.
        EmptyProgressIndicator indicator = new EmptyProgressIndicator(ModalityState.current());
        progress = indicator;
        activeWorker = new SwingWorker<T, Void>() {
            /** Выполняет расчёт в фоне с проверкой отмены окна и проекта. */
            @Override
            protected T doInBackground() {
                return ProgressManager.getInstance().runProcess(() -> compute.apply(() -> {
                    if (isCancelled() || project.isDisposed()) throw new CancellationException();
                }), indicator);
            }

            /** Доставляет результат в EDT, только если задача по-прежнему принадлежит открытому диалогу. */
            @Override
            protected void done() {
                if (this != activeWorker) return;

                activeWorker = null;
                progress = null;
                if (isCancelled() || project.isDisposed()) return;

                if (state() == Future.State.FAILED) failure.accept(exceptionNow());
                else success.accept(resultNow());
            }
        };
        activeWorker.execute();
    }

    /**
     * Отвязывает задачу до отмены, чтобы отложенный {@code done()} пропустил её результат.
     */
    public void cancel() {
        SwingWorker<?, Void> workerToCancel = activeWorker;
        activeWorker = null;

        if (progress != null) progress.cancel();
        progress = null;
        if (workerToCancel != null) workerToCancel.cancel(true);
    }
}
