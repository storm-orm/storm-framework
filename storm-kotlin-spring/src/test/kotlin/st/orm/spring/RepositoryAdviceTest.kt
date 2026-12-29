package st.orm.spring

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.AopProxyUtils
import org.springframework.aop.support.AopUtils
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import st.orm.repository.EntityRepository
import st.orm.spring.impl.RepositoryAopAutoConfiguration
import st.orm.spring.model.Visit
import st.orm.template.ORMTemplate
import java.io.IOException
import java.lang.reflect.Proxy

/**
 * Advice on a repository interface, such as `@Transactional`, applies to the repository bean, which is still found by
 * its interface, also where Spring proxies classes, as Spring Boot does by default.
 *
 * The build runs this test on Java 21, where the repository is a proxy, and on Java 24 or later, where it is an
 * instance of the class Storm writes for the interface.
 */
internal class RepositoryAdviceTest {

    interface Visits : EntityRepository<Visit, Int> {

        @Transactional
        fun advised(): Boolean = TransactionSynchronizationManager.isActualTransactionActive()

        fun plain(): Boolean = TransactionSynchronizationManager.isActualTransactionActive()

        @Transactional
        @Throws(IOException::class)
        fun exportAdvised(): Unit = throw IOException("disk full")

        @Throws(IOException::class)
        fun export(): Unit = throw IOException("disk full")
    }

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    @Import(IntegrationConfig::class)
    open class Application {

        @Bean
        open fun visits(orm: ORMTemplate): Visits = orm.repository(Visits::class)
    }

    @Test
    fun `an advised repository is a bean of its interface`() = verify(Application::class.java)

    @Test
    fun `an advised repository that Storm wraps is a bean of its interface`() = verify(Application::class.java, RepositoryAopAutoConfiguration::class.java)

    private fun verify(vararg configurations: Class<*>) {
        AnnotationConfigApplicationContext(*configurations).use { context ->
            val visits = context.getBean(Visits::class.java)
            AopUtils.isAopProxy(visits) shouldBe true
            val target = AopProxyUtils.ultimateTargetClass(visits)
            if (Runtime.version().feature() >= 24) {
                target.name shouldBe Visits::class.java.name + "\$Storm"
            } else {
                Proxy.isProxyClass(target) shouldBe true
            }
            visits.advised() shouldBe true
            visits.plain() shouldBe false
            shouldThrow<IOException> { visits.exportAdvised() }.message shouldBe "disk full"
            shouldThrow<IOException> { visits.export() }.message shouldBe "disk full"
        }
    }
}
