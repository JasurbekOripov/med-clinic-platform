package uz.medclinic.clinic.identity

import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.identity.domain.PasswordPolicy
import uz.medclinic.platform.domain.ValidationException

class PasswordPolicyTest {
    @Test
    fun `four characters are enough, fewer or blank are refused`() {
        assertThatCode { PasswordPolicy.validate("1234") }.doesNotThrowAnyException()
        assertThatCode { PasswordPolicy.validate("ab1ʻ") }.doesNotThrowAnyException()
        assertThatThrownBy { PasswordPolicy.validate("123") }.isInstanceOf(ValidationException::class.java)
        assertThatThrownBy { PasswordPolicy.validate("    ") }.isInstanceOf(ValidationException::class.java)
        assertThatThrownBy { PasswordPolicy.validate("x".repeat(73)) }.isInstanceOf(ValidationException::class.java)
    }
}
