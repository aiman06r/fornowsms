// Test helper only: the Java agent that messages.root.gradle.kts gives to every test process. Nothing here ships in the app.
plugins { `java-library` }

java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)); vendor.set(JvmVendorSpec.ADOPTIUM) } }

// Boot-Class-Path: the classes of Java itself call this code, and they only know what Java's first loader has.
tasks.jar {
    archiveFileName.set("steady.jar")
    manifest { attributes("Premain-Class" to "steady.Agent", "Boot-Class-Path" to "steady.jar", "Can-Retransform-Classes" to "true") }
}

val agent = configurations.consumable("agent")
artifacts { add(agent.name, tasks.jar) }
