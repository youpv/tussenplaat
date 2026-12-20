package nl.youp.radio

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

/** Unchunked Cast V2.0 string messages, per Open Screen's cast_channel.proto. */
internal data class RoomCastWire(
    val source: String,
    val destination: String,
    val namespace: String,
    val payload: String,
) {
    fun writeTo(output: OutputStream) {
        val packet = ByteArrayOutputStream()
        fun textField(tag: Int, text: String) {
            val bytes = text.toByteArray()
            packet.write(tag)
            var size = bytes.size
            while (size >= 128) {
                packet.write((size and 127) or 128)
                size = size ushr 7
            }
            packet.write(size)
            packet.write(bytes)
        }
        packet.write(8) // protocol_version = CASTV2_1_0
        packet.write(0)
        textField(18, source)
        textField(26, destination)
        textField(34, namespace)
        packet.write(40) // payload_type = STRING
        packet.write(0)
        textField(50, payload)
        require(packet.size() <= MAX_BYTES)
        val frame = ByteBuffer.allocate(4 + packet.size()).putInt(packet.size()).put(packet.toByteArray())
        output.write(frame.array())
        output.flush()
    }

    companion object {
        private const val MAX_BYTES = 64 * 1024

        fun read(input: DataInputStream): RoomCastWire? {
            // Only a timeout between frames is an idle heartbeat interval. Never restart mid-frame.
            val first = try {
                input.readUnsignedByte()
            } catch (_: SocketTimeoutException) {
                return null
            }
            val size = (first shl 24) or (input.readUnsignedByte() shl 16) or input.readUnsignedShort()
            require(size in 1..MAX_BYTES)
            val bytes = ByteArray(size)
            input.readFully(bytes)
            val frame = ByteBuffer.wrap(bytes)
            var version = -1
            var type = -1
            var source: String? = null
            var destination: String? = null
            var namespace: String? = null
            var payload: String? = null
            while (frame.hasRemaining()) {
                when (val tag = frame.varint()) {
                    8 -> version = frame.varint()
                    18 -> source = frame.text()
                    26 -> destination = frame.text()
                    34 -> namespace = frame.text()
                    40 -> type = frame.varint()
                    50 -> payload = frame.text()
                    64 -> require(frame.varint() == 0) // continued
                    else -> when (tag and 7) {
                        0 -> frame.varint()
                        1 -> frame.position(frame.position() + 8)
                        2 -> {
                            val length = frame.varint()
                            require(length <= frame.remaining())
                            frame.position(frame.position() + length)
                        }
                        5 -> frame.position(frame.position() + 4)
                        else -> error("Invalid Cast field")
                    }
                }
            }
            require(version == 0 && type == 0)
            return RoomCastWire(requireNotNull(source), requireNotNull(destination),
                requireNotNull(namespace), requireNotNull(payload))
        }

        private fun ByteBuffer.varint(): Int {
            var value = 0
            for (shift in 0..28 step 7) {
                val byte = get().toInt() and 255
                require(shift < 28 || byte <= 7)
                value = value or ((byte and 127) shl shift)
                if (byte < 128) return value
            }
            error("Invalid Cast varint")
        }

        private fun ByteBuffer.text(): String {
            val size = varint()
            require(size <= remaining())
            val bytes = ByteArray(size)
            get(bytes)
            return String(bytes, Charsets.UTF_8)
        }
    }
}
