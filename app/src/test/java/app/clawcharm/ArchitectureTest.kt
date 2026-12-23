package app.clawcharm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Vigila que las reglas sigan sin saber nada de Android ni de OpenClaw, y que cada carpeta grande tenga su sitio. */
class ArchitectureTest {
    private val root = File("src/main/java/app/clawcharm")
    private val files = root.walkTopDown().filter { it.extension == "kt" }.toList()
    private fun imports(f: File) = f.readLines().filter { it.startsWith("import ") }.map { it.removePrefix("import ") }
    private fun path(f: File) = f.relativeTo(root).invariantSeparatorsPath
    private val rules = files.filter { Regex("/(domain|ports)/").containsMatchIn(path(it)) }

    @Test fun `las reglas y los contratos no conocen Android ni OpenClaw`() {
        assertTrue(rules.size > 30)
        val shared = Regex("app\\.clawcharm\\.shared\\.(language|storage|time)\\..*"); val inside = Regex("app\\.clawcharm\\.\\w+\\.(domain|ports)\\..*"); val plain = Regex("(java|kotlin)\\..*")
        assertEquals(emptyList<String>(), rules.flatMap { f -> imports(f).filter { !shared.matches(it) && !inside.matches(it) && !plain.matches(it) }.map { "${path(f)}: $it" } })
        assertEquals(emptyList<String>(), rules.filter { Regex("\\bandroid\\.|org\\.json").containsMatchIn(it.readText()) }.map(::path))
    }
    @Test fun `lo compartido no depende de ninguna función`() {
        val own = listOf("app.clawcharm.shared", "app.clawcharm.R", "app.clawcharm.BuildConfig")
        // Las llaves de la conexión viven con el candado; el idioma de la llamada, con cada mascota; el banco de pruebas toca el sonido.
        val known = setOf("app.clawcharm.lock.Ident", "app.clawcharm.lock.Vault", "app.clawcharm.lock.Lock", "app.clawcharm.pets.domain.PetSettings")
        assertEquals(emptyList<String>(), files.filter { path(it).startsWith("shared/") && "testbench" !in path(it) }
            .flatMap { f -> imports(f).filter { i -> i.startsWith("app.clawcharm.") && own.none(i::startsWith) && i !in known }.map { "${path(f)}: $it" } })
    }
    @Test fun `cada archivo declara la carpeta en la que está`() = files.forEach {
        assertEquals(("app/clawcharm/" + path(it)).substringBeforeLast('/').replace('/', '.'), it.readLines().first { l -> l.startsWith("package ") }.removePrefix("package ")) }
    @Test fun `los widgets y el icono siguen donde Android los busca`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        for (n in listOf(".App", ".MainActivity", ".BigWidget", ".SmallWidget")) assertTrue(n, "android:name=\"$n\"" in m)
        for (n in Regex("android:name=\"\\.([\\w.]+)\"").findAll(m).map { it.groupValues[1] }) {
            val cls = n.substringAfterLast('.'); val dir = File(root, n.substringBeforeLast('.', "").replace('.', '/'))
            assertTrue(n, dir.listFiles()!!.any { it.extension == "kt" && Regex("class $cls\\b").containsMatchIn(it.readText()) })
        }
    }
}
