package com.margelo.nitro.queueplayer.cast.airplay

import java.io.ByteArrayOutputStream

/**
 * Binary property list (`bplist00`) codec for AirPlay control messages.
 *
 * Encodes Boolean, integers, Float/Double, String, ByteArray, List and
 * Map<String, *>. Decodes those plus null, dates (as Double seconds), UIDs
 * (as Long) and sets (as List). Decoding is bounds-checked throughout:
 * receiver bytes are untrusted.
 */
internal object AirPlayPlist {

  class FormatException(message: String) : IllegalArgumentException(message)

  private const val MAX_INPUT = 1 shl 20
  private const val MAX_OBJECTS = 1 shl 16
  private const val MAX_DEPTH = 32

  // ---- encode ----

  fun encode(root: Any): ByteArray {
    val objects = ArrayList<Any>()
    val refs = ArrayList<IntArray>()
    fun flatten(value: Any): Int {
      val index = objects.size
      objects.add(value)
      refs.add(IntArray(0))
      refs[index] = when (value) {
        is Map<*, *> -> {
          val keys = value.keys.map { it as? String ?: throw FormatException("non-string key") }
          val vals = value.values.map { it ?: throw FormatException("null value for plist") }
          (keys.map { flatten(it) } + vals.map { flatten(it) }).toIntArray()
        }
        is List<*> -> value.map { flatten(it ?: throw FormatException("null list element")) }.toIntArray()
        else -> IntArray(0)
      }
      return index
    }
    flatten(root)
    if (objects.size > MAX_OBJECTS) throw FormatException("too many objects")

    val refSize = byteWidth(objects.size.toLong())
    val out = ByteArrayOutputStream()
    out.write("bplist00".toByteArray(Charsets.US_ASCII))
    val offsets = LongArray(objects.size)

    fun writeSized(value: Long, width: Int) {
      for (i in width - 1 downTo 0) out.write(((value ushr (8 * i)) and 0xff).toInt())
    }
    fun writeMarker(type: Int, count: Int) {
      if (count < 15) {
        out.write(type or count)
      } else {
        out.write(type or 0x0f)
        writeInt(count.toLong(), ::writeSized) { out.write(it) }
      }
    }

    for ((i, value) in objects.withIndex()) {
      offsets[i] = out.size().toLong()
      when (value) {
        is Boolean -> out.write(if (value) 0x09 else 0x08)
        is Byte, is Short, is Int, is Long -> writeInt((value as Number).toLong(), ::writeSized) { out.write(it) }
        is Float, is Double -> {
          out.write(0x23)
          writeSized(java.lang.Double.doubleToRawLongBits((value as Number).toDouble()), 8)
        }
        is String -> {
          if (value.all { it.code < 0x80 }) {
            val bytes = value.toByteArray(Charsets.US_ASCII)
            writeMarker(0x50, bytes.size)
            out.write(bytes)
          } else {
            val bytes = value.toByteArray(Charsets.UTF_16BE)
            writeMarker(0x60, bytes.size / 2)
            out.write(bytes)
          }
        }
        is ByteArray -> {
          writeMarker(0x40, value.size)
          out.write(value)
        }
        is List<*> -> {
          writeMarker(0xa0, value.size)
          refs[i].forEach { writeSized(it.toLong(), refSize) }
        }
        is Map<*, *> -> {
          writeMarker(0xd0, value.size)
          refs[i].forEach { writeSized(it.toLong(), refSize) }
        }
        else -> throw FormatException("unsupported plist type ${value::class.java.simpleName}")
      }
    }

    val tableOffset = out.size().toLong()
    val offsetSize = byteWidth(tableOffset)
    offsets.forEach { writeSized(it, offsetSize) }
    repeat(6) { out.write(0) }
    out.write(offsetSize)
    out.write(refSize)
    writeSized(objects.size.toLong(), 8)
    writeSized(0, 8)
    writeSized(tableOffset, 8)
    return out.toByteArray()
  }

  private inline fun writeInt(value: Long, sized: (Long, Int) -> Unit, byte: (Int) -> Unit) {
    when {
      value in 0..0xff -> { byte(0x10); sized(value, 1) }
      value in 0..0xffff -> { byte(0x11); sized(value, 2) }
      value in 0..0xffffffffL -> { byte(0x12); sized(value, 4) }
      else -> { byte(0x13); sized(value, 8) }
    }
  }

  private fun byteWidth(max: Long): Int = when {
    max <= 0xff -> 1
    max <= 0xffff -> 2
    max <= 0xffffffffL -> 4
    else -> 8
  }

  // ---- decode ----

  fun decode(data: ByteArray): Any? {
    if (data.size < 40 || data.size > MAX_INPUT) throw FormatException("bad plist size ${data.size}")
    if (String(data, 0, 8, Charsets.US_ASCII) != "bplist00") throw FormatException("not a bplist00")
    val trailer = data.size - 32
    val offsetSize = data[trailer + 6].toInt() and 0xff
    val refSize = data[trailer + 7].toInt() and 0xff
    if (offsetSize !in setOf(1, 2, 4, 8) || refSize !in setOf(1, 2, 4, 8)) {
      throw FormatException("bad trailer widths")
    }
    val count = readUnsigned(data, trailer + 8, 8, trailer + 32)
    val top = readUnsigned(data, trailer + 16, 8, trailer + 32)
    val tableOffset = readUnsigned(data, trailer + 24, 8, trailer + 32)
    if (count < 1 || count > MAX_OBJECTS || top >= count) throw FormatException("bad object count")
    if (tableOffset < 8 || tableOffset + count * offsetSize > trailer) throw FormatException("bad offset table")
    val limit = tableOffset.toInt() // objects live between the header and the offset table
    var visited = 0

    fun objectOffset(ref: Long): Int {
      if (ref < 0 || ref >= count) throw FormatException("bad object ref")
      val off = readUnsigned(data, (tableOffset + ref * offsetSize).toInt(), offsetSize, trailer)
      if (off < 8 || off >= limit) throw FormatException("bad object offset")
      return off.toInt()
    }

    fun read(ref: Long, depth: Int): Any? {
      if (depth > MAX_DEPTH || ++visited > MAX_OBJECTS * 4) throw FormatException("plist too deep")
      var pos = objectOffset(ref)
      val marker = data[pos++].toInt() and 0xff
      val type = marker ushr 4
      var size = marker and 0x0f
      if (type in setOf(0x4, 0x5, 0x6, 0xa, 0xc, 0xd) && size == 0x0f) {
        val intMarker = data.getOrNull(pos++)?.toInt()?.and(0xff) ?: throw FormatException("truncated")
        if (intMarker ushr 4 != 0x1 || (intMarker and 0x0f) > 3) throw FormatException("bad length marker")
        val width = 1 shl (intMarker and 0x0f)
        val length = readUnsigned(data, pos, width, limit)
        if (length > MAX_INPUT) throw FormatException("length too large")
        size = length.toInt()
        pos += width
      }
      fun need(bytes: Long) {
        if (bytes < 0 || pos + bytes > limit) throw FormatException("truncated object")
      }
      return when (type) {
        0x0 -> when (marker) {
          0x00 -> null
          0x08 -> false
          0x09 -> true
          else -> throw FormatException("bad simple marker")
        }
        0x1 -> {
          if (size > 4) throw FormatException("bad int width")
          val width = 1 shl size
          need(width.toLong())
          // 16-byte ints carry the value in the low 8 bytes.
          if (width == 16) readUnsigned(data, pos + 8, 8, limit) else readSigned(data, pos, width)
        }
        0x2 -> {
          if (size != 2 && size != 3) throw FormatException("bad real width")
          need((1 shl size).toLong())
          if (size == 2) java.lang.Float.intBitsToFloat(readUnsigned(data, pos, 4, limit).toInt()).toDouble()
          else java.lang.Double.longBitsToDouble(readUnsigned(data, pos, 8, limit))
        }
        0x3 -> {
          if (marker != 0x33) throw FormatException("bad date")
          need(8)
          java.lang.Double.longBitsToDouble(readUnsigned(data, pos, 8, limit))
        }
        0x4 -> { need(size.toLong()); data.copyOfRange(pos, pos + size) }
        0x5 -> { need(size.toLong()); String(data, pos, size, Charsets.US_ASCII) }
        0x6 -> { need(size * 2L); String(data, pos, size * 2, Charsets.UTF_16BE) }
        0x8 -> { need(size + 1L); readUnsigned(data, pos, size + 1, limit) }
        0xa, 0xc -> {
          need(size.toLong() * refSize)
          List(size) { i -> read(readUnsigned(data, pos + i * refSize, refSize, limit), depth + 1) }
        }
        0xd -> {
          need(size.toLong() * refSize * 2)
          val result = LinkedHashMap<String, Any?>()
          for (i in 0 until size) {
            val key = read(readUnsigned(data, pos + i * refSize, refSize, limit), depth + 1) as? String
              ?: throw FormatException("non-string dict key")
            result[key] = read(readUnsigned(data, pos + (size + i) * refSize, refSize, limit), depth + 1)
          }
          result
        }
        else -> throw FormatException("unsupported marker 0x${marker.toString(16)}")
      }
    }
    return read(top, 0)
  }

  private fun readUnsigned(data: ByteArray, pos: Int, width: Int, limit: Int): Long {
    if (pos < 0 || width < 1 || width > 8 || pos + width > limit || pos + width > data.size) {
      throw FormatException("truncated integer")
    }
    var v = 0L
    for (i in 0 until width) v = (v shl 8) or (data[pos + i].toLong() and 0xff)
    return v
  }

  private fun readSigned(data: ByteArray, pos: Int, width: Int): Long {
    val v = readUnsigned(data, pos, width, data.size)
    // Only 8-byte ints are signed in bplist; narrower widths are unsigned.
    return v
  }
}
