package com.margelo.nitro.queueplayer.cast.airplay

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Binary plist subset used by AirPlay's media-control messages. */
internal object AirPlayPlist {
  fun encode(value: Any): ByteArray {
    data class Node(val value: Any, val refs: List<Int> = emptyList())
    val nodes = mutableListOf<Node>()
    fun add(v: Any): Int {
      val refs = when (v) {
        is Map<*, *> -> v.keys.map { add(it as String) } + v.values.map { add(requireNotNull(it)) }
        is List<*> -> v.map { add(requireNotNull(it)) }
        else -> emptyList()
      }
      nodes.add(Node(v, refs))
      return nodes.lastIndex
    }
    val root = add(value)
    val bytes = ByteArrayOutputStream()
    val out = DataOutputStream(bytes)
    out.writeBytes("bplist00")
    val offsets = mutableListOf<Int>()
    fun marker(type: Int, size: Int) {
      if (size < 15) out.writeByte(type or size)
      else { out.writeByte(type or 15); out.writeByte(0x12); out.writeInt(size) }
    }
    for (node in nodes) {
      offsets.add(bytes.size())
      when (val v = node.value) {
        is Boolean -> out.writeByte(if (v) 9 else 8)
        is Float, is Double -> { out.writeByte(0x23); out.writeDouble((v as Number).toDouble()) }
        is Number -> { out.writeByte(0x13); out.writeLong(v.toLong()) }
        is String -> {
          val data = v.toByteArray(Charsets.UTF_16BE)
          marker(0x60, data.size / 2); out.write(data)
        }
        is ByteArray -> { marker(0x40, v.size); out.write(v) }
        is List<*> -> { marker(0xa0, v.size); node.refs.forEach(out::writeInt) }
        is Map<*, *> -> { marker(0xd0, v.size); node.refs.forEach(out::writeInt) }
        else -> error("Unsupported AirPlay plist value")
      }
    }
    val table = bytes.size()
    offsets.forEach(out::writeInt)
    out.write(ByteArray(6)); out.writeByte(4); out.writeByte(4)
    out.writeLong(nodes.size.toLong()); out.writeLong(root.toLong()); out.writeLong(table.toLong())
    return bytes.toByteArray()
  }

  fun decode(data: ByteArray): Any {
    require(data.size in 40..262144 && String(data, 0, 8, Charsets.US_ASCII) == "bplist00")
    val b = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
    val trailer = data.size - 32
    fun unsigned(offset: Int, width: Int): Long {
      require(width in listOf(1, 2, 4, 8) && offset >= 0 && offset <= data.size - width)
      var n = 0L
      repeat(width) { n = (n shl 8) or (data[offset + it].toLong() and 255) }
      return n
    }
    val offsetWidth = data[trailer + 6].toInt()
    val refWidth = data[trailer + 7].toInt()
    val count = unsigned(trailer + 8, 8)
    val root = unsigned(trailer + 16, 8)
    val table = unsigned(trailer + 24, 8)
    require(count in 1..65536 && root in 0 until count && table in 8..trailer.toLong())
    require(offsetWidth in listOf(1, 2, 4, 8) && refWidth in listOf(1, 2, 4, 8))
    require(table + count * offsetWidth <= trailer)
    var visits = 0
    fun read(id: Long, depth: Int): Any {
      require(depth < 32 && ++visits < 65536 && id in 0 until count)
      val off = unsigned((table + id * offsetWidth).toInt(), offsetWidth)
      require(off in 8 until table)
      var pos = off.toInt()
      val tag = data[pos++].toInt() and 255
      val kind = tag ushr 4
      var size = tag and 15
      if (kind in listOf(4, 5, 6, 10, 13) && size == 15) {
        val lenTag = data[pos++].toInt() and 255
        require(lenTag ushr 4 == 1 && (lenTag and 15) <= 3)
        val width = 1 shl (lenTag and 15)
        val length = unsigned(pos, width)
        require(length in 0..262144)
        size = length.toInt(); pos += width
      }
      fun bounds(n: Int) { require(n >= 0 && pos.toLong() + n <= table) }
      return when (kind) {
        0 -> { require(tag == 8 || tag == 9); tag == 9 }
        1 -> { require(size <= 3); bounds(1 shl size); unsigned(pos, 1 shl size) }
        2 -> { require(size == 2 || size == 3); bounds(1 shl size)
          if (size == 2) b.getFloat(pos).toDouble() else b.getDouble(pos) }
        4 -> { bounds(size); data.copyOfRange(pos, pos + size) }
        5 -> { bounds(size); String(data, pos, size, Charsets.US_ASCII) }
        6 -> { bounds(size * 2); String(data, pos, size * 2, Charsets.UTF_16BE) }
        10 -> { bounds(size * refWidth); List(size) { read(unsigned(pos + it * refWidth, refWidth), depth + 1) } }
        13 -> {
          bounds(size * refWidth * 2)
          buildMap {
            repeat(size) { i ->
              val key = read(unsigned(pos + i * refWidth, refWidth), depth + 1) as String
              put(key, read(unsigned(pos + (size + i) * refWidth, refWidth), depth + 1))
            }
          }
        }
        else -> error("Unsupported AirPlay plist tag $tag")
      }
    }
    return read(root, 0)
  }
}
