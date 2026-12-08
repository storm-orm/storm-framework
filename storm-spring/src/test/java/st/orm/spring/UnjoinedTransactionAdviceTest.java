/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.TransactionPropagation.REQUIRED;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import clinic.StatisticsService;
import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.interceptor.MatchAlwaysTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import st.orm.TransactionOptions;
import st.orm.core.spi.TransactionRunner;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.AdviceLog;

/**
 * A statement of a template without Spring's transaction integration runs on a connection of its own, also inside a
 * Spring transaction that holds a connection of the same data source. The advice log reports it, and leaves out the
 * statements that do take part in the transaction, or that a transaction on another data source surrounds.
 */
class UnjoinedTransactionAdviceTest {

    private static final String LOGGER = "st.orm.sql.advice";

    private DataSource dataSource;
    private DataSourceTransactionManager transactionManager;
    private TransactionTemplate transactionTemplate;
    private ORMTemplate unjoined;

    @BeforeEach
    void prepare() throws SQLException {
        dataSource = dataSource("unjoinedTransaction");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS unjoined_visit (id INTEGER PRIMARY KEY)");
        }
        transactionManager = new DataSourceTransactionManager(dataSource);
        transactionTemplate = new TransactionTemplate(transactionManager);
        // The template a suspend application keeps: no Spring connection or transaction provider.
        unjoined = ORMTemplate.of(dataSource);
    }

    @AfterEach
    void restore() {
        AdviceLog.categories(List.of("correctness"));
    }

    private static DataSource dataSource(String name) {
        return DataSourceBuilder.create()
                .url("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
    }

    /** Wraps the service the way {@code @Transactional} does, with the interceptor over the given manager. */
    private static StatisticsService transactional(StatisticsService service,
                                                   DataSourceTransactionManager transactionManager) {
        var proxyFactory = new ProxyFactory(service);
        proxyFactory.addAdvice(new TransactionInterceptor(transactionManager,
                new MatchAlwaysTransactionAttributeSource()));
        return (StatisticsService) proxyFactory.getProxy();
    }

    private static long count(ORMTemplate orm) {
        return orm.query("SELECT COUNT(*) FROM unjoined_visit").getSingleResult(Long.class);
    }

    /**
     * Collects the lines of the unjoined-transaction advice while the action runs, at {@code TRACE}, which reports
     * advice every time, so what earlier tests reported does not count.
     */
    private static List<String> capture(Runnable action) {
        var context = (LoggerContext) LoggerFactory.getILoggerFactory();
        var logger = context.getLogger(LOGGER);
        var appender = new ListAppender<ILoggingEvent>();
        appender.setContext(context);
        appender.start();
        Level previous = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logger.addAppender(appender);
        // Captured events stay out of the build log.
        logger.setAdditive(false);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            logger.setAdditive(true);
            logger.setLevel(previous);
            appender.stop();
        }
        return appender.list.stream()
                .filter(event -> event.getLoggerName().equals(LOGGER + ".unjoined-transaction"))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void aStatementInsideTransactionalOnAConnectionOfItsOwnIsReported() {
        var statistics = transactional(new StatisticsService(unjoined), transactionManager);
        var lines = capture(statistics::countVisits);
        assertEquals(1, lines.size(), lines.toString());
        var line = lines.getFirst();
        assertTrue(line.startsWith("SQL advice (SELECT"), line);
        assertTrue(line.contains(", StatisticsService.java:"), line);
        assertTrue(line.contains("\tadvice: the statement ran on a connection of its own while a transaction that "
                + "the template does not take part in held a connection of the same data source"), line);
        assertTrue(line.endsWith("\t\tsee: https://orm.st/docs/advice#unjoined-transaction"), line);
    }

    @Test
    void aStatementInsideATransactionTemplateIsReported() {
        var lines = capture(() -> transactionTemplate.executeWithoutResult(status -> count(unjoined)));
        assertEquals(1, lines.size(), lines.toString());
    }

    @Test
    void aStatementOfATemplateThatJoinsIsNotReported() {
        var joined = ORMTemplate.builder(dataSource)
                .connectionProvider(new SpringConnectionProvider())
                .transactionTemplateProvider(new SpringTransactionTemplateProvider(List.of(transactionManager)))
                .build();
        var statistics = transactional(new StatisticsService(joined), transactionManager);
        assertEquals(List.of(), capture(statistics::countVisits));
    }

    @Test
    void aStatementOnTheConnectionOfTheSpringTransactionIsNotReported() {
        // Spring's connection provider hands out the connection of the transaction, whichever provider runs the
        // template's own transactions, so the write is the transaction's to roll back.
        var onSpringConnections = ORMTemplate.builder(dataSource)
                .connectionProvider(new SpringConnectionProvider())
                .build();
        assertEquals(List.of(), capture(() -> transactionTemplate.executeWithoutResult(status -> {
            onSpringConnections.query("INSERT INTO unjoined_visit (id) VALUES (1)").executeUpdate();
            status.setRollbackOnly();
        })));
        assertEquals(0, count(unjoined));
    }

    @Test
    void aStatementInABlockOfItsOwnTemplateIsNotReported() {
        // The block is the template's transaction, which the application opened on purpose.
        assertEquals(List.of(), capture(() -> transactionTemplate.executeWithoutResult(status ->
                TransactionRunner.<Long, RuntimeException>execute(new TransactionOptions(REQUIRED, null, null, null),
                        transaction -> count(unjoined)))));
    }

    @Test
    void aStatementWithoutASpringTransactionIsNotReported() {
        assertEquals(List.of(), capture(() -> count(unjoined)));
    }

    @Test
    void aSpringTransactionOnAnotherDataSourceIsNotReported() {
        var other = new TransactionTemplate(new DataSourceTransactionManager(dataSource("unjoinedTransactionOther")));
        assertEquals(List.of(), capture(() -> other.executeWithoutResult(status -> count(unjoined))));
    }

    @Test
    void aTemplateOnAConnectionIsNotReported() throws SQLException {
        try (var connection = dataSource.getConnection()) {
            var onConnection = ORMTemplate.of(connection);
            assertEquals(List.of(), capture(() -> transactionTemplate.executeWithoutResult(status ->
                    count(onConnection))));
        }
    }

    @Test
    void adviceTheApplicationAcceptsIsNotReported() {
        var statistics = transactional(new StatisticsService(unjoined), transactionManager);
        assertEquals(List.of(), capture(statistics::countVisitsOnPurpose));
    }

    @Test
    void nothingIsReportedWhileCorrectnessIsNotAskedFor() {
        AdviceLog.categories(List.of("performance"));
        assertEquals(List.of(), capture(() -> transactionTemplate.executeWithoutResult(status -> count(unjoined))));
    }
}
