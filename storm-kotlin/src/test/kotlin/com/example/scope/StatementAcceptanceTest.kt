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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.context.junit.jupiter.SpringExtension
import st.orm.AcceptAdvice
import st.orm.DbTable
import st.orm.Entity
import st.orm.PK
import st.orm.Pageable
import st.orm.repository.EntityRepository
import st.orm.template.IntegrationConfig
import st.orm.template.ORMTemplate
import st.orm.template.model.City
import st.orm.template.transaction
import st.orm.template.transactionBlocking

internal interface AcceptingCities : EntityRepository<City, Int> {

    @AcceptAdvice("unordered-limit")
    fun acceptedPage(): List<City> = select().limit(9021).resultList

    fun page(): List<City> = select().limit(9022).resultList

    /** Runs when the caller collects it, after this method has returned. */
    @AcceptAdvice("unordered-limit")
    fun acceptedStream(): Flow<City> = select().limit(9023).resultFlow

    fun stream(): Flow<City> = select().limit(9024).resultFlow
}

/** Accepts the advice on every statement its own methods issue. */
@AcceptAdvice("unordered-limit")
internal interface WhollyAcceptingCities : EntityRepository<City, Int>

/** A city read where any row will do, so a limit without an order is intended wherever it is read. */
@AcceptAdvice("unordered-limit")
@DbTable("city")
internal data class AnyCity(
    @PK val id: Int = 0,
    val name: String,
) : Entity<Int>

/** Accepts the advice for the statements its methods issue. */
@AcceptAdvice("unordered-limit")
internal class AcceptingService(private val orm: ORMTemplate) {
    fun page() {
        orm.entity(City::class).select().limit(9025).resultList
    }
}

/**
 * Advice on a statement is accepted on the entity it reads or writes, or at the call site it is reported under: the
 * method that issues the statement, its class, and the repository method or interface it runs through. Those are on
 * the stack whenever the statement runs, so the answer depends on the code alone: not on which caller ran first, and
 * not on what suspended before. The advice log runs at DEBUG, once per shape for the life of the JVM, and every
 * statement reads a page of a size no other test reads, so each has a shape of its own. This class deliberately lives outside the framework packages, since
 * frames inside them are infrastructure to the call-site walker.
 */
@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [IntegrationConfig::class])
@Sql("/data.sql")
internal open class StatementAcceptanceTest(
    @Autowired val orm: ORMTemplate,
) {

    private fun advice(action: () -> Unit): List<String> {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val logger = context.getLogger("st.orm.sql.advice")
        val appender = ListAppender<ILoggingEvent>().apply {
            this.context = context
            start()
        }
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        logger.isAdditive = false
        try {
            action()
        } finally {
            logger.detachAppender(appender)
            logger.isAdditive = true
            logger.level = null
            appender.stop()
        }
        return appender.list.map { it.formattedMessage }
    }

    @Test
    fun `accepted on a repository method it is not reported`() {
        val cities = orm.repository(AcceptingCities::class)
        advice { cities.acceptedPage() }.shouldBeEmpty()
        val reported = advice { cities.page() }
        reported shouldHaveSize 1
        reported.first() shouldContain "StatementAcceptanceTest.kt"
        reported.first() shouldContain " -> AcceptingCities.page"
    }

    @Test
    fun `accepted on a repository interface its built-in methods are not reported`() {
        val cities = orm.repository(WhollyAcceptingCities::class)
        advice { cities.page(Pageable.ofSize(9026)) }.shouldBeEmpty()
        // A query built from the repository and run here is issued here, not by the repository.
        advice { cities.select().limit(9036).resultList } shouldHaveSize 1
    }

    @Test
    fun `a flow collected after its repository method returned is accepted on that method`() {
        val cities = orm.repository(AcceptingCities::class)
        advice { runBlocking { cities.acceptedStream().toList() } }.shouldBeEmpty()
        advice { runBlocking { cities.stream().toList() } } shouldHaveSize 1
    }

    @Test
    fun `accepted on the entity it is not reported and the stack is not asked`() {
        advice { orm.entity(AnyCity::class).select().limit(9027).resultList }.shouldBeEmpty()
    }

    @Test
    fun `accepted on the class of the method that issues it it is not reported`() {
        advice { AcceptingService(orm).page() }.shouldBeEmpty()
    }

    @AcceptAdvice("unordered-limit")
    private fun acceptedInLambda() {
        val read: () -> Unit = { orm.entity(City::class).select().limit(9028).resultList }
        read()
    }

    @AcceptAdvice("unordered-limit")
    private fun acceptedInTransaction() {
        transactionBlocking { orm.entity(City::class).select().limit(9029).resultList }
    }

    @AcceptAdvice("unordered-limit")
    private suspend fun acceptedInSuspendingTransaction() {
        delay(1)
        transaction(Dispatchers.IO) {
            delay(1)
            orm.entity(City::class).select().limit(9030).resultList
        }
    }

    @Test
    fun `a lambda and the body of a transaction count as the method that declares them`() {
        advice { acceptedInLambda() }.shouldBeEmpty()
        advice { acceptedInTransaction() }.shouldBeEmpty()
        // On another thread than this test's, after suspending: nothing but the block itself is on the stack.
        advice { runBlocking(Dispatchers.Default) { acceptedInSuspendingTransaction() } }.shouldBeEmpty()
    }

    private fun shared(size: Int) {
        orm.entity(City::class).select().limit(size).resultList
    }

    @AcceptAdvice("unordered-limit")
    private fun acceptingCaller(size: Int) {
        shared(size)
    }

    @Test
    fun `a caller of the method that issues the statement does not accept for it`() {
        val reported = advice { acceptingCaller(9031) }
        reported shouldHaveSize 1
        reported.first() shouldContain "StatementAcceptanceTest.kt"
    }

    @AcceptAdvice("unordered-limit")
    private fun acceptedIssuer(size: Int) {
        orm.entity(City::class).select().limit(size).resultList
    }

    private fun issuer(size: Int) {
        orm.entity(City::class).select().limit(size).resultList
    }

    @Test
    fun `one shape issued by a method that accepts and one that does not is decided for each whichever ran first`() {
        // The accepting method first: the other is still reported.
        advice {
            acceptedIssuer(9032)
            issuer(9032)
        } shouldHaveSize 1
        // The other first: reported once, as the log reports a shape, and the accepting method is not asked again.
        advice {
            issuer(9033)
            acceptedIssuer(9033)
        } shouldHaveSize 1
    }

    private suspend fun issuesAtOnce() {
        orm.entity(City::class).select().limit(9034).resultList
    }

    private suspend fun issuesAfterSuspending() {
        delay(1)
        orm.entity(City::class).select().limit(9035).resultList
    }

    @AcceptAdvice("unordered-limit")
    private suspend fun acceptingSuspendingCaller() {
        issuesAtOnce()
        issuesAfterSuspending()
    }

    @Test
    fun `a suspending caller does not accept whether or not it is still on the stack`() {
        advice { runBlocking(Dispatchers.Default) { acceptingSuspendingCaller() } } shouldHaveSize 2
    }
}
