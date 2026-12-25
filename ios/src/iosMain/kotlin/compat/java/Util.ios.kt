package java.util

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
class UUID private constructor(private val value: Uuid) {
    override fun toString(): String = value.toString()
    override fun equals(other: Any?): Boolean = other is UUID && value == other.value
    override fun hashCode(): Int = value.hashCode()

    companion object {
        fun randomUUID(): UUID = UUID(Uuid.random())

        /** Throws [IllegalArgumentException] for anything but a canonical UUID. */
        fun fromString(text: String): UUID = UUID(Uuid.parse(text))
    }
}
