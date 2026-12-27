import groovy.json.JsonSlurper
import java.math.BigDecimal

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.kaungzinhein.shakethehouse"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kaungzinhein.shakethehouse"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters.add("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
    }
}

/**
 * Writes the drawn room as Kotlin from the art files, so those files stay the only place where
 * a box, a colour or a model file is written down. A change to any of them changes the next build.
 */
abstract class GenerateRoomArt : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val roomArt: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val tokens: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val models: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val art = JsonSlurper().parse(roomArt.get().asFile) as Map<*, *>
        val palette = JsonSlurper().parse(tokens.get().asFile) as Map<*, *>
        val option = (palette["provisional"] as Number).toInt()
        val chosen = (palette["options"] as List<*>).map { it as Map<*, *> }.first { (it["id"] as Number).toInt() == option }
        val hex = chosen["hex"] as Map<*, *>

        fun num(value: Any?) = BigDecimal(value.toString()).toPlainString() + "f"
        fun text(value: Any?) = "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
        fun vec(value: Any?) = (value as List<*>).joinToString(", ", "Vec3(", ")") { num(it) }
        fun change(value: Map<*, *>): String {
            val fields = ArrayList<String>()
            value["offset"]?.let { fields.add("offset = ${vec(it)}") }
            value["size"]?.let { fields.add("size = ${vec(it)}") }
            value["colour"]?.let { fields.add("colour = ${text(it)}") }
            (value["settled"] as Map<*, *>?)?.let { fields.add("settled = ${change(it)}") }
            (value["occupied"] as Map<*, *>?)?.let { fields.add("occupied = ${change(it)}") }
            val known = setOf("offset", "size", "colour", "settled", "occupied")
            value.keys.firstOrNull { it !in known }?.let { throw GradleException("room-art.json: a change has the unknown key $it") }
            return fields.joinToString(", ", "ArtChange(", ")")
        }
        fun part(value: Map<*, *>): String {
            val fields = arrayListOf(
                "name = ${text(value["name"])}",
                "offset = ${vec(value["offset"])}",
                "size = ${vec(value["size"])}",
                "colour = ${text(value["colour"])}",
            )
            for (key in listOf("rotateX", "rotateY", "rotateZ", "bevel")) value[key]?.let { fields.add("$key = ${num(it)}") }
            for (key in listOf("show", "hideWhenOccupied")) value[key]?.let { fields.add("$key = ${text(it)}") }
            for (key in listOf("settled", "occupied", "bedMoved")) (value[key] as Map<*, *>?)?.let { fields.add("$key = ${change(it)}") }
            val known = setOf("name", "offset", "size", "colour", "rotateX", "rotateY", "rotateZ", "bevel", "show", "hideWhenOccupied", "settled", "occupied", "bedMoved")
            value.keys.firstOrNull { it !in known }?.let { throw GradleException("room-art.json: the part ${value["name"]} has the unknown key $it") }
            return fields.joinToString(", ", "ArtPart(", ")")
        }
        fun group(id: Any?, value: Map<*, *>): String {
            val fields = arrayListOf("id = ${text(id)}")
            value["origin"]?.let { fields.add("origin = ${vec(it)}") }
            value["yawDegrees"]?.let { fields.add("yawDegrees = ${num(it)}") }
            for (key in listOf("show", "target", "zone")) value[key]?.let { fields.add("$key = ${text(it)}") }
            if (value["boardEdges"] == true) fields.add("boardEdges = true")
            fields.add("tokens = listOf(${(value["tokens"] as List<*>).joinToString(", ") { text(it) }})")
            (value["bedMoved"] as Map<*, *>?)?.let { moved ->
                fields.add("bedMovedOrigin = ${vec(moved["origin"])}")
                moved["yawDegrees"]?.let { fields.add("bedMovedYawDegrees = ${num(it)}") }
            }
            val parts = (value["parts"] as List<*>).joinToString(",\n") { "            " + part(it as Map<*, *>) }
            fields.add("parts = listOf(\n$parts,\n        )")
            return fields.joinToString(",\n        ", "ArtGroup(\n        ", ",\n    )")
        }

        val bodies = (art["bodies"] as Map<*, *>).entries.toList()
        val fittings = (art["fittings"] as Map<*, *>).entries.toList()
        val out = StringBuilder()
        out.append("// Written by the build from art/room-art.json and art/tokens.json. Change those files, not this one.\n")
        out.append("package com.kaungzinhein.shakethehouse.model\n\n")
        out.append("object RoomArtData {\n")
        out.append("    const val BOARD_BEVEL = ${num(art["boardBevel"])}\n")
        out.append("    const val PALETTE_OPTION = $option\n")
        out.append("    const val ROUGHNESS = ${num(palette["roughness"])}\n")
        out.append("    const val METALLIC = ${num(palette["metallic"])}\n\n")
        out.append("    /** Colour names and their sRGB values, as 0xRRGGBB. */\n")
        out.append("    val colours: Map<String, Int> = mapOf(\n")
        for ((name, value) in hex) {
            val digits = value.toString().removePrefix("#")
            if (!Regex("[0-9A-Fa-f]{6}").matches(digits)) throw GradleException("tokens.json: $name is not a six digit colour")
            out.append("        ${text(name)} to 0x${digits.uppercase()},\n")
        }
        out.append("    )\n\n")
        out.append("    val bodies: List<ArtGroup> = listOf(${bodies.indices.joinToString(", ") { "body$it()" }})\n\n")
        out.append("    val fittings: List<ArtGroup> = listOf(${fittings.indices.joinToString(", ") { "fitting$it()" }})\n")
        bodies.forEachIndexed { i, entry -> out.append("\n    private fun body$i() = ${group(entry.key, entry.value as Map<*, *>)}\n") }
        fittings.forEachIndexed { i, entry -> out.append("\n    private fun fitting$i() = ${group(entry.key, entry.value as Map<*, *>)}\n") }
        out.append("}\n")

        val file = outputDir.get().file("com/kaungzinhein/shakethehouse/model/RoomArtData.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(out.toString())

        // The model files, as art/models/manifest.json lists them.
        val manifest = JsonSlurper().parse(models.get().asFile) as Map<*, *>
        val listed = (manifest["files"] as List<*>).map { it as Map<*, *> }
        val shadow = listed.firstOrNull { it["strengthRange"] != null }
            ?: throw GradleException("manifest.json: no file gives a strengthRange for the shadow")
        val data = StringBuilder()
        data.append("// Written by the build from art/models/manifest.json. Change that file, not this one.\n")
        data.append("package com.kaungzinhein.shakethehouse.model\n\n")
        data.append("object RoomModelData {\n")
        data.append("    /** How solid the shadow under a piece is at its darkest. */\n")
        data.append("    const val SHADOW_STRENGTH = ${num((shadow["strengthRange"] as List<*>)[1])}\n\n")
        data.append("    val files: List<ModelFile> = listOf(\n")
        for (entry in listed) {
            val fields = arrayListOf(
                "id = ${text(entry["id"])}",
                "file = ${text(entry["file"])}",
                "kind = ${text(entry["kind"])}",
                "triangles = ${(entry["triangles"] as Number).toInt()}",
                "vertices = ${(entry["vertices"] as Number).toInt()}",
            )
            entry["collisionSize"]?.let { fields.add("collisionSize = ${vec(it)}") }
            entry["anchorInShelf"]?.let { fields.add("anchorInShelf = ${vec(it)}") }
            data.append("        ModelFile(${fields.joinToString(", ")}),\n")
        }
        data.append("    )\n}\n")
        outputDir.get().file("com/kaungzinhein/shakethehouse/model/RoomModelData.kt").asFile.writeText(data.toString())
    }
}

/** Puts the model files the manifest lists where the app can open them. A listed file that is missing stops the build. */
abstract class PackRoomModels : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val models: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun pack() {
        val from = models.get().asFile
        val into = outputDir.get().dir("models").asFile
        into.deleteRecursively()
        into.mkdirs()
        val manifest = JsonSlurper().parse(from.resolve("manifest.json")) as Map<*, *>
        for (entry in manifest["files"] as List<*>) {
            val name = (entry as Map<*, *>)["file"].toString()
            val file = from.resolve(name)
            if (!file.isFile) throw GradleException("manifest.json lists $name, which is not in art/models")
            file.copyTo(into.resolve(name))
        }
    }
}

val generateRoomArt = tasks.register<GenerateRoomArt>("generateRoomArt") {
    roomArt.set(rootProject.layout.projectDirectory.file("art/room-art.json"))
    tokens.set(rootProject.layout.projectDirectory.file("art/tokens.json"))
    models.set(rootProject.layout.projectDirectory.file("art/models/manifest.json"))
    outputDir.set(layout.buildDirectory.dir("generated/roomArt/kotlin"))
}

val packRoomModels = tasks.register<PackRoomModels>("packRoomModels") {
    models.set(rootProject.layout.projectDirectory.dir("art/models"))
    outputDir.set(layout.buildDirectory.dir("generated/roomModels/assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(generateRoomArt, GenerateRoomArt::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(packRoomModels, PackRoomModels::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    implementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.ui.tooling.preview)
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
