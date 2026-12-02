package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XlsxTest {

    /** Classeur minimal : chaînes partagées + une feuille. */
    private fun classeur(chaines: List<String>, lignes: String): ByteArray {
        val sortie = ByteArrayOutputStream()
        ZipOutputStream(sortie).use { z ->
            fun ajouter(nom: String, xml: String) {
                z.putNextEntry(ZipEntry(nom)); z.write(xml.toByteArray()); z.closeEntry()
            }
            ajouter("[Content_Types].xml", "<Types/>")
            ajouter(
                "xl/sharedStrings.xml",
                """<?xml version="1.0" encoding="UTF-8"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
                    chaines.joinToString("") { "<si><t>$it</t></si>" } + "</sst>",
            )
            ajouter(
                "xl/worksheets/sheet1.xml",
                """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>$lignes</sheetData></worksheet>""",
            )
        }
        return sortie.toByteArray()
    }

    @Test
    fun courbeDeChargeExcel() {
        // 46032 = 10/01/2026 ; 0,27083 = 6h30.
        val octets = classeur(
            listOf("Identifiant PRM", "Unité", "W", "Horodate", "Valeur"),
            """<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c></row>""" +
                """<row r="2"><c r="A2" t="s"><v>3</v></c><c r="B2" t="s"><v>4</v></c></row>""" +
                """<row r="3"><c r="A3"><v>46032.270833333336</v></c><c r="B3"><v>2000</v></c></row>""" +
                """<row r="4"><c r="A4"><v>46032.291666666664</v></c><c r="B4"><v>1000</v></c></row>""" +
                """<row r="5"><c r="A5"><v>46032.9375</v></c><c r="B5"><v>600</v></c></row>""",
        )
        assertTrue(Xlsx.estXlsx(octets))
        assertFalse(Xlsx.estXlsx("Date;Valeur".toByteArray()))
        val m = Linky.lire(Xlsx.versLinky(Xlsx.lignes(octets))).getOrThrow()
        assertEquals(3, m.size)
        assertEquals(LocalDateTime.of(2026, 1, 10, 6, 0), m[0].debut)
        assertEquals(1000.0, m[0].wh, 0.01) // 2000 W pendant 30 min
    }

    @Test
    fun dateEtHeureSepareesEtJournalier() {
        val horaire = classeur(
            listOf("Date", "Heure", "kWh"),
            """<row><c t="s"><v>0</v></c><c t="s"><v>1</v></c><c t="s"><v>2</v></c></row>""" +
                """<row><c t="inlineStr"><is><t>10/01/2026</t></is></c><c><v>0.25</v></c><c><v>0.5</v></c></row>""" +
                """<row><c t="inlineStr"><is><t>10/01/2026</t></is></c><c><v>0.2708333333</v></c><c><v>0.7</v></c></row>""",
        )
        val m = Linky.lire(Xlsx.versLinky(Xlsx.lignes(horaire))).getOrThrow()
        assertEquals(LocalDateTime.of(2026, 1, 10, 5, 30), m[0].debut)
        assertEquals(700.0, m[1].wh, 0.01)

        val journalier = classeur(
            listOf("Date", "Consommation (Wh)"),
            """<row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>""" +
                """<row r="2"><c r="A2"><v>46032</v></c><c r="C2"><v>10000</v></c></row>""" +
                """<row r="3"><c r="A3"><v>46033</v></c><c r="C3"><v>12000</v></c></row>""",
        )
        val j = Linky.lire(Xlsx.versLinky(Xlsx.lignes(journalier))).getOrThrow()
        assertEquals(2, j.size)
        assertEquals(24 * 60L, j[0].minutes)
        assertEquals(12000.0, j[1].wh, 0.01)
    }
}
