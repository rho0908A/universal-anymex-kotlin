package com.universalruntime.sync

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Minimal DEX reader.
 *
 * The sync tool has to know the *actual* method surface of an upstream APK without an Android device,
 * dex2jar or the Android SDK. Reading `method_ids` directly from the DEX is enough and makes the
 * compatibility check fast, offline and dependency-free.
 *
 * Only public API descriptors are extracted; nothing is executed.
 */
object DexParser {

    private val DEX_NAME = Regex("classes(\\d*)\\.dex")

    fun parseApk(apk: File, classes: List<String>): ApiSurface {
        require(apk.isFile) { "APK not found: ${apk.absolutePath}" }
        val wanted = classes.associateWith { "L${it.replace('.', '/')};" }
        val found = wanted.values.associateWith { mutableSetOf<String>() }

        var dexCount = 0
        var classCount = 0

        ZipFile(apk).use { zip ->
            val entries = zip.entries().asSequence()
                .filter { DEX_NAME.matches(it.name) }
                .sortedBy { it.name }
                .toList()
            check(entries.isNotEmpty()) { "APK contains no classes*.dex: ${apk.absolutePath}" }

            for (entry in entries) {
                val bytes = zip.getInputStream(entry).readBytes()
                val parsed = parseDex(bytes, found.keys)
                dexCount++
                classCount += parsed.classCount
                parsed.methods.forEach { (descriptor, methods) ->
                    found[descriptor]?.addAll(methods)
                }
            }
        }

        return ApiSurface(
            hostMethods = found[wanted[classes[0]]].orEmpty(),
            loggerMethods = found[wanted[classes[1]]].orEmpty(),
            dexFiles = dexCount,
            classCount = classCount,
        )
    }

    private class ParsedDex(val methods: Map<String, Set<String>>, val classCount: Int)

    private fun parseDex(bytes: ByteArray, wantedDescriptors: Set<String>): ParsedDex {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4).also { buffer.get(it) }
        check(magic.contentEquals(byteArrayOf(0x64, 0x65, 0x78, 0x0A))) { "Not a DEX file" }

        val stringIdsSize = buffer.getInt(0x38)
        val stringIdsOff = buffer.getInt(0x3C)
        val typeIdsSize = buffer.getInt(0x40)
        val typeIdsOff = buffer.getInt(0x44)
        val protoIdsOff = buffer.getInt(0x4C)
        val methodIdsSize = buffer.getInt(0x58)
        val methodIdsOff = buffer.getInt(0x5C)
        val classDefsSize = buffer.getInt(0x60)
        val classDefsOff = buffer.getInt(0x64)

        val stringCache = HashMap<Int, String>(stringIdsSize)
        fun stringAt(index: Int): String? {
            if (index < 0 || index >= stringIdsSize) return null
            stringCache[index]?.let { return it }
            val dataOff = buffer.getInt(stringIdsOff + index * 4)
            var offset = dataOff
            // skip uleb128 utf16 length
            while (true) {
                val b = bytes[offset].toInt() and 0xFF
                offset++
                if (b and 0x80 == 0) break
            }
            val start = offset
            while (bytes[offset].toInt() != 0) offset++
            val value = decodeMutf8(bytes, start, offset - start)
            stringCache[index] = value
            return value
        }

        fun typeAt(index: Int): String? {
            if (index < 0 || index >= typeIdsSize) return null
            val descriptorIdx = buffer.getInt(typeIdsOff + index * 4)
            return stringAt(descriptorIdx)
        }

        val wanted = wantedDescriptors.toSet()
        val result = HashMap<String, MutableSet<String>>()

        // Locate the type indices of the classes we care about.
        val wantedTypeIndices = HashMap<Int, String>()
        for (i in 0 until typeIdsSize) {
            val descriptor = typeAt(i) ?: continue
            if (descriptor in wanted) wantedTypeIndices[i] = descriptor
        }

        // Only public methods form the API surface; private helpers are implementation details and
        // their renames must not be reported as upstream API changes.
        val publicMethodIndices = if (wantedTypeIndices.isEmpty()) {
            emptyMap()
        } else {
            publicMethodIndices(buffer, bytes, classDefsOff, classDefsSize, wantedTypeIndices.keys)
        }

        if (wantedTypeIndices.isNotEmpty()) {
            for (i in 0 until methodIdsSize) {
                val base = methodIdsOff + i * 8
                val classIdx = buffer.getShort(base).toInt() and 0xFFFF
                val descriptor = wantedTypeIndices[classIdx] ?: continue
                if (publicMethodIndices[classIdx]?.contains(i) != true) continue
                val protoIdx = buffer.getShort(base + 2).toInt() and 0xFFFF
                val nameIdx = buffer.getInt(base + 4)
                val name = stringAt(nameIdx) ?: continue
                if (name.startsWith("<") || name.contains('$')) continue

                val protoBase = protoIdsOff + protoIdx * 12
                val returnType = typeAt(buffer.getInt(protoBase + 4)) ?: continue
                val paramsOff = buffer.getInt(protoBase + 8)
                val params = StringBuilder()
                if (paramsOff != 0) {
                    val size = buffer.getInt(paramsOff)
                    for (p in 0 until size) {
                        val typeIdx = buffer.getShort(paramsOff + 4 + p * 2).toInt() and 0xFFFF
                        params.append(typeAt(typeIdx) ?: "")
                    }
                }
                val signature = "$name(${params})$returnType"
                result.getOrPut(descriptor) { mutableSetOf() }.add(signature)
            }
        }

        return ParsedDex(result, classDefsSize)
    }

    /**
     * Reads each class_def's class_data_item to find which method indices are ACC_PUBLIC.
     * class_def_item layout: class_idx u2, access_flags u2, superclass_idx u2, interfaces_off u4,
     * source_file_idx u4, annotations_off u4, class_data_off u4, static_values_off u4.
     */
    private fun publicMethodIndices(
        buffer: ByteBuffer,
        bytes: ByteArray,
        classDefsOff: Int,
        classDefsSize: Int,
        wantedTypeIndices: Set<Int>,
    ): Map<Int, Set<Int>> {
        val result = HashMap<Int, Set<Int>>()
        for (i in 0 until classDefsSize) {
            val base = classDefsOff + i * 32
            val classIdx = buffer.getShort(base).toInt() and 0xFFFF
            if (classIdx !in wantedTypeIndices) continue
            val classDataOff = buffer.getInt(base + 24)
            if (classDataOff == 0) {
                result[classIdx] = emptySet()
                continue
            }
            val public = mutableSetOf<Int>()
            var offset = classDataOff
            fun uleb(): Int {
                var shift = 0
                var value = 0
                while (true) {
                    val b = bytes[offset].toInt() and 0xFF
                    offset++
                    value = value or ((b and 0x7F) shl shift)
                    if (b and 0x80 == 0) return value
                    shift += 7
                }
            }

            val staticFields = uleb()
            val instanceFields = uleb()
            val directMethods = uleb()
            val virtualMethods = uleb()
            repeat(staticFields + instanceFields) {
                uleb() // field_idx_diff
                uleb() // access_flags
            }
            var methodIndex = 0
            repeat(directMethods) {
                methodIndex += uleb()
                val flags = uleb()
                uleb() // code_off
                if (flags and 0x1 != 0) public.add(methodIndex)
            }
            methodIndex = 0
            repeat(virtualMethods) {
                methodIndex += uleb()
                val flags = uleb()
                uleb() // code_off
                if (flags and 0x1 != 0) public.add(methodIndex)
            }
            result[classIdx] = public
        }
        return result
    }

    /** Modified UTF-8 (DEX string data), including 2-byte null and CESU-8 surrogate pairs. */
    private fun decodeMutf8(bytes: ByteArray, offset: Int, length: Int): String {
        val out = StringBuilder(length)
        var i = offset
        val end = offset + length
        while (i < end) {
            val a = bytes[i].toInt() and 0xFF
            when {
                a == 0 -> break
                a < 0x80 -> {
                    out.append(a.toChar())
                    i += 1
                }
                a and 0xE0 == 0xC0 && i + 1 < end -> {
                    val b = bytes[i + 1].toInt() and 0xFF
                    out.append((((a and 0x1F) shl 6) or (b and 0x3F)).toChar())
                    i += 2
                }
                a and 0xF0 == 0xE0 && i + 2 < end -> {
                    val b = bytes[i + 1].toInt() and 0xFF
                    val c = bytes[i + 2].toInt() and 0xFF
                    out.append((((a and 0x0F) shl 12) or ((b and 0x3F) shl 6) or (c and 0x3F)).toChar())
                    i += 3
                }
                else -> i += 1
            }
        }
        return out.toString()
    }
}

/** Parsed method signature helpers, e.g. `aniyomiSearch(Landroid/content/Context;Ljava/lang/String;ZLjava/lang/String;ILjava/util/List;Ljava/util/Map;)Ljava/util/Map;` */
data class MethodSignature(val name: String, val parameters: List<String>, val returns: String) {

    val parameterCount: Int get() = parameters.size

    companion object {
        fun parse(signature: String): MethodSignature? {
            val open = signature.indexOf('(')
            val close = signature.indexOf(')', startIndex = open + 1)
            if (open <= 0 || close <= open) return null
            val name = signature.substring(0, open)
            val paramsPart = signature.substring(open + 1, close)
            val returns = signature.substring(close + 1)
            val params = mutableListOf<String>()
            var i = 0
            while (i < paramsPart.length) {
                val start = i
                while (i < paramsPart.length && paramsPart[i] == '[') i++
                if (i >= paramsPart.length) break
                when (paramsPart[i]) {
                    'L' -> {
                        while (i < paramsPart.length && paramsPart[i] != ';') i++
                        i++
                    }
                    else -> i++
                }
                params += paramsPart.substring(start, i)
            }
            return MethodSignature(name, params, returns)
        }
    }
}
