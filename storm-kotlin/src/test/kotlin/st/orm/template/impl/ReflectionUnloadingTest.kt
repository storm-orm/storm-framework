package st.orm.template.impl

import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import st.orm.Data
import st.orm.Entity
import st.orm.PK
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy

/** Storm can outlive an application, as in a server. The reflection then does not keep the classes of it in memory. */
internal class ReflectionUnloadingTest {

    data class Country(
        @PK val id: Int = 0,
        val name: String,
    ) : Entity<Int>

    interface Greeting {
        fun greeting(): String = "hello"
    }

    @Test
    fun `the classes of a stopped application are released`() {
        val application = runApplication()
        var collections = 0
        while (!application.refersTo(null) && collections++ < 200) {
            System.gc()
            Thread.sleep(10)
        }
        application.refersTo(null).shouldBeTrue()
    }

    private fun runApplication(): WeakReference<ClassLoader> {
        val application = Application()
        val reflection = ORMReflectionImpl()
        val country = application.loadClass(Country::class.java.name)
        reflection.getId(country.getConstructor(Int::class.java, String::class.java).newInstance(1, "NL") as Data) shouldBe 1
        val greeting = application.loadClass(Greeting::class.java.name)
        val proxy = Proxy.newProxyInstance(application, arrayOf(greeting)) { _, _, _ -> null }
        reflection.execute(proxy, greeting.getMethod("greeting")) shouldBe "hello"
        return WeakReference(application)
    }

    /** Loads its own copy of this test and the types in it. */
    private class Application : ClassLoader(ReflectionUnloadingTest::class.java.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (!name.startsWith(ReflectionUnloadingTest::class.java.name)) {
                return super.loadClass(name, resolve)
            }
            return findLoadedClass(name) ?: parent.getResourceAsStream(name.replace('.', '/') + ".class")!!.use {
                val bytes = it.readAllBytes()
                defineClass(name, bytes, 0, bytes.size)
            }
        }
    }
}
