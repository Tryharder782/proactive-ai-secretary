package ai.lifemanager.escalator.escalation

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

object AlarmLedgerSerializer : Serializer<AlarmLedger> {
    private val json = Json { ignoreUnknownKeys = true }
    override val defaultValue = AlarmLedger()

    override suspend fun readFrom(input: InputStream): AlarmLedger = try {
        json.decodeFromString<AlarmLedger>(input.readBytes().decodeToString())
    } catch (error: SerializationException) {
        throw CorruptionException("Invalid alarm ledger", error)
    } catch (error: IllegalArgumentException) {
        throw CorruptionException("Invalid alarm ledger values", error)
    }

    override suspend fun writeTo(t: AlarmLedger, output: OutputStream) {
        output.write(json.encodeToString(t).encodeToByteArray())
    }
}
