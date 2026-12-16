package dev.configpassage.idea.settings;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.environment.EnvironmentConfig;
import java.beans.PropertyChangeListener;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import javax.swing.event.SwingPropertyChangeSupport;
import org.jetbrains.annotations.NotNull;

/**
 * Хранит YAML с корнями контуров, исключениями, текстом заглушки и правилом удаления из массивов.
 * Направление и вид миграции запоминаются в личном рабочем пространстве пользователя.
 */
@Service(Service.Level.PROJECT)
@State(name = "ConfigPassageEnvironments", storages = @Storage("configPassage.xml"))
public final class EnvironmentSettings implements PersistentStateComponent<EnvironmentSettings.Data> {
    /** Публичное поле сериализуется IDEA вместе с исходными комментариями и переносами строк. */
    public static final class Data {
        public String yaml = """
                # Относительные пути считаются от каталога проекта.
                environments:
                  dev: dev
                  test: test
                  prod: prod
                placeholder: "%s"
                arrayRemoval: confirm
                exclude: []
                # Например: exclude: ["**/local.yaml", "generated/**"]
                """.formatted(Choice.PLACEHOLDER_TEXT);
    }

    private static final String SOURCE = "ConfigPassage.lastReference";
    private static final String TARGETS = "ConfigPassage.lastTargets";
    private static final boolean DEFAULT_TABLE_MODE = true;
    private static final String TABLE_MODE = "ConfigPassage.tableMode";
    private static final String SPLIT_KEYS = "ConfigPropagation.splitNewKeys";
    private final Project project;
    private final PropertiesComponent workspace;
    private final SwingPropertyChangeSupport changes = new SwingPropertyChangeSupport(this, true);
    private volatile Data data = new Data();

    /** IDEA создаёт сервис при первом обращении из этого проекта. */
    public EnvironmentSettings(Project project) {
        this.project = project;
        workspace = PropertiesComponent.getInstance(project);
    }

    /** {@return состояние, которое IDEA запишет при сохранении настроек проекта} */
    @Override
    public @NotNull Data getState() {
        return data;
    }

    /** Загружает ранее сохранённый YAML при открытии проекта. */
    @Override
    public void loadState(@NotNull Data saved) {
        data = saved;
        changes.firePropertyChange("settings", null, null);
    }

    /** {@return сохранённый текст для редактора настроек} */
    public String yaml() {
        return data.yaml;
    }

    /** {@return выбран ли табличный режим для этого проекта. По умолчанию открывается общая таблица} */
    public boolean tableMode() {
        return workspace.getBoolean(TABLE_MODE, DEFAULT_TABLE_MODE);
    }

    /** {@return нужно ли выводить отдельные строки для новых ключей. Для старых проектов включено по умолчанию} */
    public boolean splitNewKeys() {
        return workspace.getBoolean(SPLIT_KEYS, true);
    }

    /** {@return эталон последнего подтверждённого запуска в рабочем пространстве пользователя} */
    public String lastReference() {
        return workspace.getValue(SOURCE);
    }

    /** {@return цели последнего подтверждённого запуска или пустой список для нового проекта} */
    public List<String> lastTargets() {
        return Objects.requireNonNullElse(workspace.getList(TARGETS), List.of());
    }

    /**
     * Сохраняет подтверждённое направление в рабочем пространстве текущего пользователя.
     * @param reference имя эталонного контура
     * @param targets имена отмеченных целей в порядке отображения
     */
    public void remember(String reference, List<String> targets) {
        workspace.setValue(SOURCE, reference);
        workspace.setList(TARGETS, targets);
        changes.firePropertyChange("direction", null, null);
    }

    /**
     * Разбирает YAML проекта, разрешая относительные корни от каталога открытого проекта.
     * @param yaml полный текст из редактора настроек
     * @return проверенные корни и правила для новой миграции
     * @throws IllegalArgumentException если проект без локального корня или нарушена схема настроек
     */
    public EnvironmentConfig parse(String yaml) {
        String base = project.getBasePath();
        if (base == null) throw new IllegalArgumentException("Откройте проект с локальной корневой папкой");
        return EnvironmentConfig.parse(yaml, Path.of(base));
    }

    /**
     * Проверяет весь черновик до сохранения. Личный выбор интерфейса не попадает в общий YAML проекта.
     * @param yaml подтверждённый пользователем текст настроек
     * @param tableMode открывать общую таблицу вместо очереди файлов
     * @param splitNewKeys раскрывать новые объекты до конечных ключей в таблице
     */
    public void update(String yaml, boolean tableMode, boolean splitNewKeys) {
        parse(yaml);
        data.yaml = yaml;
        workspace.setValue(TABLE_MODE, tableMode, DEFAULT_TABLE_MODE);
        workspace.setValue(SPLIT_KEYS, splitNewKeys, true);
        changes.firePropertyChange("settings", null, null);
    }

    /**
     * Синхронизирует боковую панель и стартовый диалог в потоке Swing, в том числе при перезагрузке проекта.
     * @param owner содержимое панели или диалог, при закрытии которого подписка снимается
     * @param reload перечитать настройки, сохранив текущие отметки у доступных контуров
     * @param restore показать последнее подтверждённое направление миграции
     */
    public void listen(Disposable owner, Runnable reload, Runnable restore) {
        PropertyChangeListener listener = event -> {
            if ("direction".equals(event.getPropertyName())) restore.run();
            else reload.run();
        };
        changes.addPropertyChangeListener(listener);
        Disposer.register(owner, () -> changes.removePropertyChangeListener(listener));
    }
}
