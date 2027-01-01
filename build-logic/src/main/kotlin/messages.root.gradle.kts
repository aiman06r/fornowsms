// Applied by the root project only. Applying it puts the Android, Kotlin, KSP and
// Roborazzi plugins of build-logic on the classpath of every module, so modules name them without a version.

// On a Mac, Java can stand still for ever in a long test process: threads suddenly have all signals blocked, and Java
// needs them (docs/build/speed/DATA.md, "Java that stood still"). So every test process of every module
// - gets the agent :core:steady, which sets the signals right again. It needs Java 25;
// - is ended by force when it gives no sign of life for 2 minutes, or when its task runs for 15 minutes: the longest full
//   run of a module is about 4 minutes. The task fails then. Gradle's own limit only asks the process to end, and a
//   process that stands still does not hear it; it is the second guard, one minute later.
subprojects {
    if (path == ":core:steady") return@subprojects
    val steady = configurations.create("steady") { isCanBeConsumed = false }
    dependencies.add(steady.name, dependencies.project(mapOf("path" to ":core:steady", "configuration" to "agent")))

    tasks.withType<Test>().configureEach {
        val task = path
        val signs = temporaryDir.resolve("steady")
        val limit = java.time.Duration.ofMinutes(15)
        timeout.set(limit.plusMinutes(1))
        javaLauncher.set(project.extensions.getByType<JavaToolchainService>().launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
            vendor.set(JvmVendorSpec.ADOPTIUM)
        })
        jvmArgs("--enable-native-access=ALL-UNNAMED", "-XX:+UnlockDiagnosticVMOptions", "-XX:-ImplicitNullChecks")
        jvmArgumentProviders.add(Steady(steady, signs))
        doFirst {
            signs.deleteRecursively()
            signs.mkdirs()
            val gradle = ProcessHandle.current()
            // A later run of the same task writes its own word here, and this guard ends.
            val run = signs.resolve("run")
            val mine = System.nanoTime().toString()
            run.writeText(mine)
            val start = System.nanoTime()
            kotlin.concurrent.thread(isDaemon = true, name = "test guard") {
                while (true) {
                    Thread.sleep(10_000)
                    if (runCatching { run.readText() }.getOrNull() != mine) break
                    val over = System.nanoTime() - start > limit.toNanos()
                    val silent = System.currentTimeMillis() - 120_000
                    val ended = signs.listFiles().orEmpty().filter { it.name.startsWith("alive-") && (over || it.lastModified() < silent) }.map { it.name.removePrefix("alive-").toLong() }
                    gradle.descendants().filter { it.pid() in ended && "Gradle Test Executor" in it.info().commandLine().orElse("") }.forEach {
                        System.err.println("$task: test process ${it.pid()} ${if (over) "ran for ${limit.toMinutes()} minutes" else "stood still for 2 minutes"} and was ended by force")
                        it.destroyForcibly()
                    }
                    if (over) break
                }
            }
        }
    }
}
