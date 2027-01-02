package com.maksforge.larder.picker

/** What Android's picker calls a file or folder: the server's id in the book, then the path. */
internal data class DocumentId(
    val serverId: String,
    val path: List<String>,
) {
    val parent get() = copy(path = path.dropLast(1))

    fun child(name: String) = copy(path = path + name)

    override fun toString() = (listOf(serverId) + path).joinToString("/")

    companion object {
        /** Null for what [toString] never makes. */
        fun parse(text: String): DocumentId? {
            val parts = text.split('/')
            if (parts.any { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }) return null
            return DocumentId(parts.first(), parts.drop(1))
        }
    }
}
