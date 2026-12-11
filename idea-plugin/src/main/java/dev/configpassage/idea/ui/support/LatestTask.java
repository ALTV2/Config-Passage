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
    private Request<?> active;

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
        active = new Request<>(compute, success, failure);
        active.execute();
    }

    /** Отвязывает запрос до отмены, чтобы даже синхронный вызов {@code done()} пропустил его результат. */
    public void cancel() {
        Request<?> request = active;
        active = null;
        if (request == null) return;

        request.indicator.cancel();
        request.cancel(true);
    }

    /** Один запуск со своим индикатором. Повторный запуск не меняет модальность уже работающего запроса. */
    private final class Request<T> extends SwingWorker<T, Void> {
        private final EmptyProgressIndicator indicator = new EmptyProgressIndicator(ModalityState.current());
        private final Function<Runnable, T> compute;
        private final Consumer<T> success;
        private final Consumer<Throwable> failure;

        /** Запоминает обработчики и текущую модальность окна до передачи работы фоновому потоку. */
        private Request(Function<Runnable, T> compute, Consumer<T> success, Consumer<Throwable> failure) {
            this.compute = compute;
            this.success = success;
            this.failure = failure;
        }

        /** При чтении нового файла VFS должна передавать события в открытый модальный диалог. */
        @Override
        protected T doInBackground() {
            return ProgressManager.getInstance().runProcess(() -> compute.apply(this::checkCancelled), indicator);
        }

        /** Прерывает длительный обход файлов, когда окно отменило запрос или проект уже закрыт. */
        private void checkCancelled() {
            if (isCancelled() || project.isDisposed()) throw new CancellationException();
        }

        /** Доставляет результат в поток Swing только для последнего запроса ещё открытого проекта. */
        @Override
        protected void done() {
            if (this != active) return;
            active = null;
            if (isCancelled() || project.isDisposed()) return;

            if (state() == Future.State.FAILED) failure.accept(exceptionNow());
            else success.accept(resultNow());
        }
    }
}
