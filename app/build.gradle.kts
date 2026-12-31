import java.net.URI

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

fun escapeJavaStringLiteral(value: String): String {
  val sb = StringBuilder("\"")
  for (c in value) {
    when (c) {
      '\\' -> sb.append("\\\\")
      '"' -> sb.append("\\\"")
      '\b' -> sb.append("\\b")
      '\t' -> sb.append("\\t")
      '\n' -> sb.append("\\n")
      '\u000C' -> sb.append("\\f")
      '\r' -> sb.append("\\r")
      in '\u0000'..'\u001F', in '\u007F'..'\u009F' -> sb.append(String.format("\\u%04x", c.code))
      else -> sb.append(c)
    }
  }
  sb.append("\"")
  return sb.toString()
}

val releaseKeystore = file(
  System.getenv("KEYSTORE_PATH") ?: System.getenv("MYAPP_UPLOAD_STORE_FILE") ?: "${rootDir}/my-upload-key.jks"
)
val allowLocalDebugReleaseSigning = providers.gradleProperty("smalltrader.allowInsecureDebugSigningForRelease")
  .map(String::toBoolean)
  .orElse(false)
val hasReleaseSigning = releaseKeystore.isFile &&
  !System.getenv("STORE_PASSWORD").isNullOrBlank() && !System.getenv("KEY_PASSWORD").isNullOrBlank()

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.smalltrader.psdukx"
    minSdk = 24
    targetSdk = 36
    versionCode = 22
    versionName = "1.4.16"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    buildConfigField("boolean", "ASSISTANT_V2", (project.findProperty("smalltrader.assistantV2")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_PROFILES", (project.findProperty("smalltrader.assistantProfiles")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_FOLLOW_UPS", (project.findProperty("smalltrader.assistantFollowUps")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_ALIASES", (project.findProperty("smalltrader.assistantAliases")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_BALANCE_CHOICES", (project.findProperty("smalltrader.assistantBalanceChoices")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_RECEIPT_LIFECYCLE", (project.findProperty("smalltrader.assistantReceiptLifecycle")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_SALE_HANDOFF", (project.findProperty("smalltrader.assistantSaleHandoff")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_CATALOGUE_PRICES", (project.findProperty("smalltrader.assistantCataloguePrices")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_WORKFLOWS", (project.findProperty("smalltrader.assistantWorkflows")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_RECORDS", (project.findProperty("smalltrader.assistantRecords")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_UPDATES", (project.findProperty("smalltrader.assistantUpdates")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_DRAFTS", (project.findProperty("smalltrader.assistantDrafts")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_CATALOG", (project.findProperty("smalltrader.assistantCatalog")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_DIRECTORIES", (project.findProperty("smalltrader.assistantDirectories")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_QUOTES", (project.findProperty("smalltrader.assistantQuotes")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_PURCHASES", (project.findProperty("smalltrader.assistantPurchases")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_INVENTORY", (project.findProperty("smalltrader.assistantInventory")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_CORRECTIONS", (project.findProperty("smalltrader.assistantCorrections")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_STOCK_OPENINGS", (project.findProperty("smalltrader.assistantStockOpenings")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_STATEMENTS", (project.findProperty("smalltrader.assistantStatements")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_SHARING", (project.findProperty("smalltrader.assistantSharing")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_STAFF_REPORTS", (project.findProperty("smalltrader.assistantStaffReports")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_STAFF", (project.findProperty("smalltrader.assistantStaff")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_PAYROLL_REVERSALS", (project.findProperty("smalltrader.assistantPayrollReversals")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_PAYROLL", (project.findProperty("smalltrader.assistantPayroll")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_RETURNS", (project.findProperty("smalltrader.assistantReturns")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_PURCHASE_RETURNS", (project.findProperty("smalltrader.assistantPurchaseReturns")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_OPENINGS", (project.findProperty("smalltrader.assistantOpenings")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_POSTING", (project.findProperty("smalltrader.assistantPosting")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_RECEIVING", (project.findProperty("smalltrader.assistantReceiving")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_AMENDMENTS", (project.findProperty("smalltrader.assistantAmendments")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("boolean", "ASSISTANT_MEDIA", (project.findProperty("smalltrader.assistantMedia")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    // Only synthetic tests opt in directly through AssistantSession. Keep camera and gallery off.
    buildConfigField("boolean", "ASSISTANT_DOCUMENTS", "false")
    val staffReadWorkspace = project.findProperty("smalltrader.staffReadWorkspace")?.toString()?.toBoolean() ?: false
    val configuredPropertyOrigin = project.findProperty("smalltrader.staffWorkspaceOrigin")?.toString()?.trim()
    val staffWorkspaceOrigin = if (configuredPropertyOrigin != null) {
      if (configuredPropertyOrigin.isBlank()) "unconfigured" else configuredPropertyOrigin
    } else {
      "https://account.palsync.net"
    }

    buildConfigField("boolean", "OFFLINE_OWNER_PILOT", (project.findProperty("smalltrader.offlineOwnerPilot")?.toString()?.toBooleanStrictOrNull() ?: false).toString())
    buildConfigField("String", "OFFLINE_CATALOG_MAX_PAGES", escapeJavaStringLiteral(project.findProperty("smalltrader.offlineCatalogMaxPages")?.toString() ?: ""))
    buildConfigField("String", "OFFLINE_CATALOG_MAX_PRODUCTS", escapeJavaStringLiteral(project.findProperty("smalltrader.offlineCatalogMaxProducts")?.toString() ?: ""))
    buildConfigField("boolean", "STAFF_READ_WORKSPACE", staffReadWorkspace.toString())
    buildConfigField("String", "STAFF_WORKSPACE_ORIGIN", escapeJavaStringLiteral(staffWorkspaceOrigin))
    buildConfigField("boolean", "STAFF_ALLOW_HTTP_LOOPBACK", "false")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      storeFile = releaseKeystore
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Only an explicit local-development override can select debug signing.
      signingConfig = signingConfigs.getByName(if (allowLocalDebugReleaseSigning.get()) "debugConfig" else "release")
      buildConfigField("boolean", "STAFF_ALLOW_HTTP_LOOPBACK", "false")
    }
    create("benchmark") {
      initWith(getByName("release"))
      matchingFallbacks += listOf("release")
      signingConfig = signingConfigs.getByName("debugConfig")
      buildConfigField("boolean", "STAFF_ALLOW_HTTP_LOOPBACK", "false")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
      val staffAllowHttpLoopback = project.findProperty("smalltrader.staffAllowHttpLoopback")?.toString()?.toBoolean() ?: false
      buildConfigField("boolean", "STAFF_ALLOW_HTTP_LOOPBACK", staffAllowHttpLoopback.toString())
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { test ->
        val testForkEvery = project.findProperty("smalltrader.testForkEvery")?.toString()?.toLongOrNull() ?: 20L
        test.forkEvery = testForkEvery
        test.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        val ioParallelism = project.findProperty("smalltrader.testIoParallelism")?.toString()?.takeIf { it.isNotBlank() } ?: "8"
        test.systemProperty("kotlinx.coroutines.io.parallelism", ioParallelism)
        if (project.findProperty("smalltrader.lowThreadTests")?.toString()?.toBoolean() == true) {
          test.maxParallelForks = 1
          test.maxHeapSize = "768m"
          test.jvmArgs(
            "-XX:ActiveProcessorCount=1",
            "-XX:+UseSerialGC",
            "-XX:-TieredCompilation",
            "-XX:CICompilerCount=1",
            "-Xss512k",
            "-XX:ReservedCodeCacheSize=256m"
          )
        }
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // Preserve the animation/runtime versions previously selected by Navigation.
  implementation("androidx.compose.animation:animation:1.7.2")
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)

  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.okhttp)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.mockwebserver)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  ksp(libs.androidx.room.compiler)
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

abstract class ValidateReleaseOriginTask : DefaultTask() {
  @get:Input
  abstract val configuredOrigin: Property<String>

  @TaskAction
  fun validate() {
    val origin = configuredOrigin.get().trim()
    if (origin.isBlank() || origin.equals("unconfigured", ignoreCase = true)) {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN is empty or unconfigured. A valid production HTTPS origin (e.g. https://account.palsync.net) is mandatory.")
    }
    val uri = try {
      URI(origin)
    } catch (e: Exception) {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN is not a valid URI: '$origin'. Error: ${e.message}")
    }
    if (uri.scheme != "https") {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN must use secure HTTPS. Found: '$origin'")
    }
    if (uri.host.isNullOrBlank()) {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN must have a valid host. Found: '$origin'")
    }
    if (!uri.rawUserInfo.isNullOrBlank()) {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN must not contain user credentials. Found: '$origin'")
    }
    if (!uri.rawPath.isNullOrBlank() && uri.rawPath != "/") {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN must not contain a path component. Found: '$origin'")
    }
    if (!uri.rawQuery.isNullOrBlank()) {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN must not contain a query string. Found: '$origin'")
    }
    if (!uri.rawFragment.isNullOrBlank()) {
      throw GradleException("Release build distribution rejected: STAFF_WORKSPACE_ORIGIN must not contain a fragment. Found: '$origin'")
    }
  }
}

val validateReleaseOrigin = tasks.register<ValidateReleaseOriginTask>("validateReleaseOrigin") {
  configuredOrigin.set(
    providers.gradleProperty("smalltrader.staffWorkspaceOrigin")
      .map { it.trim().ifBlank { "unconfigured" } }
      .orElse("https://account.palsync.net")
  )
}

tasks.matching {
  it.name.startsWith("packageRelease") ||
  it.name.startsWith("assembleRelease") ||
  it.name.startsWith("bundleRelease") ||
  it.name == "preReleaseBuild"
}.configureEach {
  dependsOn(validateReleaseOrigin)
}

abstract class RequireReleaseSigningTask : DefaultTask() {
  @get:Input
  abstract val signingConfigured: Property<Boolean>

  @TaskAction
  fun validate() {
    if (!signingConfigured.get()) {
      throw GradleException("Release packaging requires an existing release keystore and signing passwords. Use the debug build for local testing.")
    }
  }
}

val requireReleaseSigning = tasks.register<RequireReleaseSigningTask>("requireReleaseSigning") {
  signingConfigured.set(allowLocalDebugReleaseSigning.map { it || hasReleaseSigning })
}

tasks.matching {
  // AGP uses MergeResources here for compilation, lint and R8. Keep all other packaging guarded.
  (it.name.startsWith("packageRelease") && it.name != "packageReleaseResources") ||
  it.name.startsWith("assembleRelease") ||
  it.name.startsWith("bundleRelease") ||
  it.name.startsWith("installRelease") ||
  it.name == "buildReleasePreBundle" ||
  it.name == "signingConfigWriterRelease" ||
  it.name == "writeReleaseSigningConfigVersions" ||
  it.name == "signReleaseBundle"
}.configureEach {
  dependsOn(requireReleaseSigning)
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
  mustRunAfter(requireReleaseSigning)
}
