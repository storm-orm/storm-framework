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
package com.example.scope

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.jdbc.datasource.DriverManagerDataSource
import st.orm.AcceptAdvice
import st.orm.core.template.impl.AdviceLog
import st.orm.core.template.impl.SlowStatementLog
import st.orm.template.ORMTemplate
import st.orm.template.RetryConflicts
import st.orm.template.transaction
import st.orm.template.transactionBlocking
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * Advice on a transaction is accepted at the call site the transaction is reported under: the method that runs it,
 * or its class. A blocking transaction completes with that method on the stack, which is read then. A suspending one
 * completes on the dispatcher that ran its block, where no caller is on the stack, so it is read where the block is
 * entered: the one frame of the application that is on the stack there whatever suspended before. This class
 * deliberately lives outside the framework packages, since frames inside them are infrastructure to the call-site
 * walker.
 */
internal class TransactionAcceptanceTest {

    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var orm: ORMTemplate

    @BeforeEach
    fun createDatabase() {
        RetryConflicts.remaining.set(0)
        dataSource = DriverManagerDataSource("jdbc:h2:mem:acceptance${databases.incrementAndGet()};DB_CLOSE_DELAY=-1", "sa", "")
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE ALIAS CONFLICT FOR \"${RetryConflicts::class.java.name}.conflict\"")
            }
        }
        orm = ORMTemplate.of(dataSource)
        AdviceLog.categories(listOf("correctness", "performance", "design"))
        SlowStatementLog.transactionThreshold(Duration.ofMillis(50))
        SlowStatementLog.limit(0)
    }

    @AfterEach
    fun dropDatabase() {
        AdviceLog.categories(listOf("correctness"))
        SlowStatementLog.transactionThreshold(SlowStatementLog.DEFAULT_TRANSACTION_THRESHOLD)
        SlowStatementLog.limit(SlowStatementLog.DEFAULT_LIMIT)
        dataSource.connection.use { connection -> connection.createStatement().use { it.execute("SHUTDOWN") } }
    }

    /** The lines the advice log and the slow statement log report on the transactions the action runs. */
    private class Reported(val advice: List<String>, val slow: List<String>)

    /**
     * Runs the action on a thread of its own, so nothing of this test is on the stack where a block is entered, and
     * collects what both logs report.
     */
    private fun reported(action: suspend () -> Unit): Reported {
        var advice: List<String> = emptyList()
        val slow = capture("st.orm.sql.slow", Level.WARN) {
            advice = capture("st.orm.sql.advice", Level.INFO) {
                runBlocking(Dispatchers.Default) { action() }
            }
        }
        return Reported(advice, slow)
    }

    private fun capture(name: String, level: Level, action: () -> Unit): List<String> {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val logger = context.getLogger(name)
        val appender = ListAppender<ILoggingEvent>().apply {
            setContext(context)
            start()
        }
        val previous = logger.level
        logger.level = level
        logger.addAppender(appender)
        logger.isAdditive = false
        try {
            action()
        } finally {
            logger.detachAppender(appender)
            logger.isAdditive = true
            logger.level = previous
            appender.stop()
        }
        return appender.list.map { it.formattedMessage }
    }

    private fun read() {
        orm.query("SELECT 1").resultList
    }

    /** Holds its transaction idle by design, as a batch import does, after suspending once before it begins. */
    @AcceptAdvice("idle-transaction")
    suspend fun accepted() {
        delay(1)
        transaction(Dispatchers.IO) {
            read()
            delay(120)
        }
    }

    /** The same transaction, without accepting the advice. */
    suspend fun notAccepted() {
        delay(1)
        transaction(Dispatchers.IO) {
            read()
            delay(120)
        }
    }

    @Test
    fun `accepted on the method that runs the transaction it is reported by neither log`() {
        val reported = reported {
            accepted()
            accepted()
        }
        reported.advice shouldBe emptyList()
        reported.slow shouldBe emptyList()
    }

    @Test
    fun `not accepted it is reported by both logs under the site that began it`() {
        val reported = reported { notAccepted() }
        reported.advice shouldHaveSize 1
        reported.advice.first() shouldStartWith "SQL advice (transaction): TransactionAcceptanceTest.kt:"
        reported.advice.first() shouldContain "#idle-transaction"
        reported.slow shouldHaveSize 1
        reported.slow.first() shouldContain "#idle-transaction"
    }

    /** Another method that does not accept the advice; the advice log reports a site once. */
    suspend fun neitherAccepted() {
        delay(1)
        transaction(Dispatchers.IO) {
            read()
            delay(120)
        }
    }

    @Test
    fun `each transaction is decided by the method that runs it whichever ran before`() {
        val reported = reported {
            accepted()
            neitherAccepted()
            accepted()
            neitherAccepted()
        }
        reported.advice shouldHaveSize 1
        reported.slow shouldHaveSize 2
    }

    /** A lambda is part of the method that declares it, here on a dispatcher the method itself is not on. */
    @AcceptAdvice("idle-transaction")
    suspend fun acceptedThroughLambda() = withContext(Dispatchers.Default) {
        delay(1)
        transaction(Dispatchers.IO) {
            read()
            delay(120)
        }
    }

    /** A coroutine launched from a lambda runs with neither the lambda nor the method on its stack. */
    @AcceptAdvice("idle-transaction")
    suspend fun acceptedThroughLaunchedCoroutine() = coroutineScope {
        launch(Dispatchers.Default) {
            delay(1)
            transaction(Dispatchers.IO) {
                read()
                delay(120)
            }
        }
        Unit
    }

    @Test
    fun `a lambda and a coroutine launched in one count as the method that declares them`() {
        val reported = reported {
            acceptedThroughLambda()
            acceptedThroughLaunchedCoroutine()
        }
        reported.advice shouldBe emptyList()
        reported.slow shouldBe emptyList()
    }

    /** Accepts the advice for every transaction its methods run. */
    @AcceptAdvice("idle-transaction")
    class AcceptingImporter(private val orm: ORMTemplate) {
        suspend fun import() {
            delay(1)
            transaction(Dispatchers.IO) {
                orm.query("SELECT 1").resultList
                delay(120)
            }
        }
    }

    @Test
    fun `accepted on the class of the method that runs the transaction it is not reported`() {
        val reported = reported { AcceptingImporter(orm).import() }
        reported.advice shouldBe emptyList()
        reported.slow shouldBe emptyList()
    }

    /** Runs its transaction with its caller on the stack: nothing has suspended since the call. */
    suspend fun runsAtOnce() {
        transaction(Dispatchers.IO) {
            read()
            delay(120)
        }
    }

    /** Runs its transaction after suspending, which takes its caller off the stack. */
    suspend fun runsAfterSuspending() {
        delay(1)
        transaction(Dispatchers.IO) {
            read()
            delay(120)
        }
    }

    /** Accepts the advice, and runs no transaction itself. */
    @AcceptAdvice("idle-transaction")
    suspend fun acceptingCaller() {
        runsAtOnce()
        runsAfterSuspending()
    }

    @Test
    fun `a caller of the method that runs the transaction does not accept for it whether or not it is on the stack`() {
        val reported = reported { acceptingCaller() }
        reported.advice shouldHaveSize 2
        reported.slow shouldHaveSize 2
    }

    /** Fails transiently once, so the block reruns after a pause that takes this method off the stack. */
    @AcceptAdvice("idle-transaction")
    suspend fun acceptedRerun() {
        RetryConflicts.remaining.set(1)
        transaction(Dispatchers.IO, retries = 1) {
            orm.query("SELECT CONFLICT()").resultList
            delay(120)
        }
    }

    /** The same rerun, without accepting the advice. */
    suspend fun notAcceptedRerun() {
        RetryConflicts.remaining.set(1)
        transaction(Dispatchers.IO, retries = 1) {
            orm.query("SELECT CONFLICT()").resultList
            delay(120)
        }
    }

    @Test
    fun `a rerun is accepted by the method that runs the block`() {
        val reported = reported { acceptedRerun() }
        reported.advice shouldBe emptyList()
        reported.slow shouldBe emptyList()
    }

    @Test
    fun `a rerun is reported under the site that began the block`() {
        val reported = reported { notAcceptedRerun() }
        reported.advice shouldHaveSize 1
        reported.advice.first() shouldStartWith "SQL advice (transaction): TransactionAcceptanceTest.kt:"
        reported.slow shouldHaveSize 1
        reported.slow.first() shouldContain ", TransactionAcceptanceTest.kt:"
    }

    /** Holds its blocking transaction idle by design. */
    @AcceptAdvice("idle-transaction")
    fun acceptedBlocking() {
        transactionBlocking {
            read()
            Thread.sleep(120)
        }
    }

    /** The same blocking transaction, without accepting the advice. */
    fun notAcceptedBlocking() {
        transactionBlocking {
            read()
            Thread.sleep(120)
        }
    }

    /** Accepts the advice, and runs no transaction itself. */
    @AcceptAdvice("idle-transaction")
    fun acceptingBlockingCaller() {
        notAcceptedBlocking()
    }

    @Test
    fun `a blocking transaction is accepted on the method that runs it and not on a caller of that method`() {
        val accepted = reported { acceptedBlocking() }
        accepted.advice shouldBe emptyList()
        accepted.slow shouldBe emptyList()
        val reported = reported { acceptingBlockingCaller() }
        reported.advice shouldHaveSize 1
        reported.advice.first() shouldStartWith "SQL advice (transaction): TransactionAcceptanceTest.kt:"
        reported.slow shouldHaveSize 1
    }

    private companion object {
        val databases = AtomicInteger()
    }
}
