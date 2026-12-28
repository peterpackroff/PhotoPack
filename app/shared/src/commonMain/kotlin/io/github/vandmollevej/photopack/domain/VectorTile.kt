package io.github.vandmollevej.photopack.domain

// The vector tiles of the street map (the Mapbox Vector Tile format, a protocol buffer), read as far as the app draws them.

/** A shape of a tile: [type] 1 is points, 2 lines and 3 areas; each part is x and y in turn, in the units of the tile. */
class TileFeature(val type: Int, val tags: Map<String, String>, val parts: List<IntArray>)

class TileLayer(val name: String, val extent: Int, val features: List<TileFeature>)

private class Reader(val bytes: ByteArray, var at: Int, val end: Int) {
    fun more() = at < end

    fun varint(): Long {
        var value = 0L
        var shift = 0
        while (at < end) {
            val b = bytes[at++].toInt()
            value = value or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return value
            shift += 7
        }
        throw IllegalArgumentException("a tile that ends in a number")
    }

    /** The bytes of a field with a length. */
    fun sub(): Reader {
        val length = varint().toInt()
        require(length >= 0 && length <= end - at) { "a tile that is cut off" }
        val reader = Reader(bytes, at, at + length)
        at += length
        return reader
    }

    fun text(): String = bytes.decodeToString(at, end)

    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> at += 8
            2 -> sub()
            5 -> at += 4
            else -> throw IllegalArgumentException("an unknown kind of field")
        }
    }
}

/** The layers of a tile whose names are in [wanted]. */
fun parseTile(bytes: ByteArray, wanted: Set<String>): List<TileLayer> {
    val tile = Reader(bytes, 0, bytes.size)
    val layers = mutableListOf<TileLayer>()
    while (tile.more()) {
        val key = tile.varint().toInt()
        if (key shr 3 == 3 && key and 7 == 2) {
            parseLayer(tile.sub(), wanted)?.let(layers::add)
        } else {
            tile.skip(key and 7)
        }
    }
    return layers
}

private fun parseLayer(layer: Reader, wanted: Set<String>): TileLayer? {
    var name = ""
    var extent = 4096
    val keys = mutableListOf<String>()
    val values = mutableListOf<String>()
    val features = mutableListOf<Reader>()
    while (layer.more()) {
        val key = layer.varint().toInt()
        when (key shr 3) {
            1 -> name = layer.sub().text()
            2 -> features.add(layer.sub())
            3 -> keys.add(layer.sub().text())
            4 -> values.add(parseValue(layer.sub()))
            5 -> extent = layer.varint().toInt()
            else -> layer.skip(key and 7)
        }
    }
    if (name !in wanted) return null
    return TileLayer(name, extent, features.map { parseFeature(it, keys, values) })
}

// Only texts are used (classes and names); a number is kept as empty text so that the positions of the values stay.
private fun parseValue(value: Reader): String {
    var text = ""
    while (value.more()) {
        val key = value.varint().toInt()
        if (key shr 3 == 1) text = value.sub().text() else value.skip(key and 7)
    }
    return text
}

private fun parseFeature(feature: Reader, keys: List<String>, values: List<String>): TileFeature {
    var type = 0
    val tags = mutableMapOf<String, String>()
    val parts = mutableListOf<IntArray>()
    while (feature.more()) {
        val key = feature.varint().toInt()
        when (key shr 3) {
            2 -> {
                val packed = feature.sub()
                while (packed.more()) {
                    val k = keys.getOrNull(packed.varint().toInt())
                    val v = values.getOrNull(packed.varint().toInt())
                    if (k != null && v != null) tags[k] = v
                }
            }
            3 -> type = feature.varint().toInt()
            4 -> parseGeometry(feature.sub(), parts)
            else -> feature.skip(key and 7)
        }
    }
    return TileFeature(type, tags, parts)
}

private fun parseGeometry(geometry: Reader, parts: MutableList<IntArray>) {
    var x = 0
    var y = 0
    var part = mutableListOf<Int>()
    fun close() {
        if (part.isNotEmpty()) parts.add(part.toIntArray())
        part = mutableListOf()
    }
    while (geometry.more()) {
        val command = geometry.varint().toInt()
        val id = command and 7
        val count = command ushr 3
        if (id == 7) {
            // Back to the first point of the ring.
            if (part.size >= 2) {
                part.add(part[0])
                part.add(part[1])
            }
            continue
        }
        repeat(count) {
            if (id == 1) close()
            val dx = geometry.varint().toInt()
            val dy = geometry.varint().toInt()
            x += (dx ushr 1) xor -(dx and 1)
            y += (dy ushr 1) xor -(dy and 1)
            part.add(x)
            part.add(y)
        }
    }
    close()
}
