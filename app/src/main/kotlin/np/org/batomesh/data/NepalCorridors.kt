package np.org.batomesh.data

enum class CorridorKind { HIGHWAY, TRAIL }

data class NepalCorridor(
    val id: String,
    val nameEn: String,
    val nameNe: String,
    val kind: CorridorKind,
    val refLat: Double,
    val refLon: Double
)

object NepalCorridors {
    val all: List<NepalCorridor> = listOf(
        // Major Highways
        NepalCorridor("PRITHVI", "Prithvi Highway", "पृथ्वी राजमार्ग", CorridorKind.HIGHWAY, 27.8055, 84.7410),
        NepalCorridor("MUGLING", "Mugling–Narayanghat", "मुग्लिङ–नारायणगढ", CorridorKind.HIGHWAY, 27.8261, 84.5133),
        NepalCorridor("BP", "BP Highway", "बी.पी. राजमार्ग", CorridorKind.HIGHWAY, 27.3860, 85.8180),
        NepalCorridor("ARANIKO", "Araniko Highway", "अरनिको राजमार्ग", CorridorKind.HIGHWAY, 27.7810, 85.8930),
        NepalCorridor("SIDDHARTHA", "Siddhartha Highway", "सिद्धार्थ राजमार्ग", CorridorKind.HIGHWAY, 27.8685, 83.5450),
        NepalCorridor("KARNALI", "Karnali Highway", "कर्णाली राजमार्ग", CorridorKind.HIGHWAY, 29.1460, 81.6530),
        NepalCorridor("MAHENDRA", "Mahendra Highway", "महेन्द्र राजमार्ग", CorridorKind.HIGHWAY, 27.4290, 85.0320),
        NepalCorridor("PASANG", "Pasang Lhamu Highway", "पासाङ ल्हामु राजमार्ग", CorridorKind.HIGHWAY, 28.1110, 85.2910),

        // Major Mountain Trails
        NepalCorridor("EBC", "Everest Base Camp (EBC)", "सगरमाथा आधार शिविर", CorridorKind.TRAIL, 27.8069, 86.7140),
        NepalCorridor("ABC", "Annapurna Circuit / ABC", "अन्नपूर्ण पदमार्ग", CorridorKind.TRAIL, 28.5300, 83.8780),
        NepalCorridor("MUSTANG", "Upper Mustang", "उपल्लो मुस्ताङ", CorridorKind.TRAIL, 29.1830, 83.9570),
        NepalCorridor("MANASLU", "Manaslu Circuit", "मनास्लु पदमार्ग", CorridorKind.TRAIL, 28.5497, 84.5597),
        NepalCorridor("LANGTANG", "Langtang Valley", "लाङटाङ उपत्यका", CorridorKind.TRAIL, 28.2130, 85.5500),
        NepalCorridor("RARA", "Rara Trail", "रारा ताल पदमार्ग", CorridorKind.TRAIL, 29.5290, 82.0830)
    )

    fun findById(id: String): NepalCorridor? = all.firstOrNull { it.id.equals(id, ignoreCase = true) }

    fun displayName(id: String, isNepali: Boolean): String {
        val c = findById(id) ?: return id
        return if (isNepali) c.nameNe else c.nameEn
    }
}
