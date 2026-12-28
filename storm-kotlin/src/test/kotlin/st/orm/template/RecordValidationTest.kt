package st.orm.template

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.context.junit.jupiter.SpringExtension
import st.orm.Convert
import st.orm.Converter
import st.orm.Data
import st.orm.Entity
import st.orm.FK
import st.orm.PK
import st.orm.PersistenceException
import st.orm.repository.entity
import kotlin.reflect.KClass
import kotlin.time.Duration

@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [IntegrationConfig::class])
@Sql("/data.sql")
internal open class RecordValidationTest(
    @Autowired val orm: ORMTemplate,
) {

    data class VarField(
        @PK val id: Int = 0,
        private var invalidField: Int,
    ) : Entity<Int>

    data class PrivateField(
        @PK val id: Int = 0,
        private val invalidField: Int,
    ) : Entity<Int>

    @JvmInline
    value class Email(val value: String)

    @JvmInline
    value class Size(val value: Int)

    class EmailConverter : Converter<String, Email> {
        override fun toDatabase(value: Email?): String = checkNotNull(value).value
        override fun fromDatabase(dbValue: String?): Email = Email(checkNotNull(dbValue))
    }

    data class ValueClassKey(@PK val id: Size) : Entity<Size>

    data class ValueClassColumn(@PK val id: Int = 0, val email: Email) : Entity<Int>

    data class NullableValueClassColumn(@PK val id: Int = 0, val size: Size?) : Entity<Int>

    data class ConvertedValueClass(
        @PK val id: Int = 0,
        @Convert(converter = EmailConverter::class) val email: Email,
    ) : Entity<Int>

    data class UnsignedColumn(@PK val id: Int = 0, val size: UInt) : Entity<Int>

    data class DurationColumn(@PK val id: Int = 0, val stay: Duration) : Entity<Int>

    data class Contact(val phone: String, val email: Email)

    data class InlineValueClass(@PK val id: Int = 0, val contact: Contact) : Entity<Int>

    data class ReferringToValueClass(@PK val id: Int = 0, @FK val owner: ValueClassColumn) : Entity<Int>

    class ContactConverter : Converter<String, Contact> {
        override fun toDatabase(value: Contact?): String = checkNotNull(value).let { "${it.phone} ${it.email.value}" }
        override fun fromDatabase(dbValue: String?): Contact = checkNotNull(dbValue).split(" ").let { Contact(it[0], Email(it[1])) }
    }

    data class ConvertedContact(
        @PK val id: Int = 0,
        @Convert(converter = ContactConverter::class) val contact: Contact,
    ) : Data

    @Test
    fun `component of a value class should be refused`() {
        fun message(type: KClass<out Entity<*>>) = assertThrows<PersistenceException> { orm.entity(type as KClass<Entity<Any>>) }.cause?.message
        val reason = "as its type, which a component cannot have. Declare it with the type that"
        message(ValueClassKey::class) shouldBe "ValueClassKey.id has the value class Size $reason Size wraps."
        message(ValueClassColumn::class) shouldBe "ValueClassColumn.email has the value class Email $reason Email wraps."
        message(NullableValueClassColumn::class) shouldBe "NullableValueClassColumn.size has the value class Size $reason Size wraps."
        message(ConvertedValueClass::class) shouldBe "ConvertedValueClass.email has the value class Email $reason Email wraps."
        message(UnsignedColumn::class) shouldBe "UnsignedColumn.size has the value class UInt $reason UInt wraps."
        message(DurationColumn::class) shouldBe "DurationColumn.stay has the value class Duration $reason Duration wraps."
        message(InlineValueClass::class) shouldBe "Contact.email has the value class Email $reason Email wraps."
        message(ReferringToValueClass::class) shouldBe "ValueClassColumn.email has the value class Email $reason Email wraps."
    }

    data class VisitContact(val visit: Int, val contact: Contact)

    data class ContactRow(@Convert(converter = ContactConverter::class) val contact: Contact)

    @Test
    fun `component of a value class in a result type should be refused`() {
        fun message(resultType: KClass<*>) = assertThrows<PersistenceException> {
            orm.query("SELECT 1, '555', 'betty@clinic.org'").getResultList(resultType)
        }.message
        val expected = "Contact.email has the value class Email as its type, which a component cannot have. Declare it with the type that Email wraps."
        message(VisitContact::class) shouldContain expected
        message(Contact::class) shouldContain expected
    }

    @Test
    fun `value class inside a converted value of a result type should be accepted`() {
        orm.query("SELECT '555 betty@clinic.org'").getSingleResult(ContactRow::class) shouldBe
            ContactRow(Contact("555", Email("betty@clinic.org")))
    }

    @Test
    fun `value class as a result type should take the value it wraps`() {
        orm.query("SELECT 'betty@clinic.org'").getSingleResult(Email::class) shouldBe Email("betty@clinic.org")
    }

    @Test
    fun `value class inside a converted value should be accepted`() {
        val contact = orm.query { "SELECT 1, '555 owner@example.com'" }.getSingleResult(ConvertedContact::class)
        contact shouldBe ConvertedContact(1, Contact("555", Email("owner@example.com")))
    }

    @Test
    fun `entity with var field should throw PersistenceException`(): Unit = runBlocking {
        assertThrows<PersistenceException> {
            orm.entity(VarField::class)
        }
    }

    @Test
    fun `entity with private field should throw PersistenceException`(): Unit = runBlocking {
        assertThrows<PersistenceException> {
            orm.entity(PrivateField::class)
        }
    }
}
