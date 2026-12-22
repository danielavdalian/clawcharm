plugins {
    id("com.android.application") version "8.11.0" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
// Permite compilar fuera de la carpeta (rutas largas de Windows): -PoutDir=C:/ruta/corta
val outDir = providers.gradleProperty("outDir").orNull
if (outDir != null) allprojects { layout.buildDirectory.set(file("$outDir/${project.name}")) }
