package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Decision;

/** Неизменяемые решения для сценариев миграции. Карты путей и ручной ввод каждый тест создаёт сам. */
final class MigrationFixtures {
    /** Синхронный тест завершается без запроса на отмену. */
    static final Runnable CHECK = () -> {};
    static final Decision TAKE_REFERENCE = new Decision(Choice.REFERENCE);
    static final Decision USE_PLACEHOLDER = new Decision(Choice.PLACEHOLDER);
    static final Decision SKIP_ADDITION = new Decision(Choice.SKIP);
    static final Decision KEEP_ITEM = new Decision(Choice.KEEP);
    static final Decision DELETE_ITEM = new Decision(Choice.DELETE);

    /** Общим данным тестов не требуется экземпляр. */
    private MigrationFixtures() {}
}
