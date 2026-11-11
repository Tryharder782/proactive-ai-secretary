# Android AppFunctions reference (A-11)

Verified 2026-11-06 against published Google Maven sources and the API 37 emulator.

P-16 (2026-11-11): inventory now contains six functions, including cancel_timer(taskId: String).
It validates the exact UUID and calls the authenticated idempotent timer-stop endpoint directly,
then confirms typed local cleanup. API 37 indexing/execution and repeat cancellation pass with an
injected backend. The inventory test compares the XML count to the generated ID set.

P-10a (2026-11-10): current inventory contains five functions, adding start_timer(seconds: Int,
title: String? = null). The API 37 system indexed the generated ID and executed the function
with an injected HTTP backend, retaining timer_seconds=30 in the real local scheduler and
returning its local confirmation. Zero seconds was rejected before another HTTP call.

- Runtime and compiler: `androidx.appfunctions:appfunctions:1.0.0-rc01` and
  `androidx.appfunctions:appfunctions-compiler:1.0.0-rc01`.
- KSP: `com.google.devtools.ksp` 2.3.13; built successfully with AGP 9.2.1, built-in Kotlin 2.2.10,
  Gradle 9.4.1, JDK 21 and compileSdk 37. No Kotlin Android plugin or legacy aggregation option.
- `appfunctions-service` is an obsolete separate artifact; do not keep alpha01 beside the rc01 runtime.
- The old skill's `AppFunctionContext` parameter and `androidx.appfunctions.service.AppFunction`
  annotation are obsolete for this version. Use the service's own applicationContext.

## Provider and generated artifacts

```kotlin
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "ProactiveMcpAppFunctionService",
    appFunctionXmlFileName = "proactive_app_functions"
)
abstract class BaseProactiveMcpAppFunctionService : AppFunctionService() {
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun reschedule_freeform(freeformVoiceExcuse: String): String = TODO()
}
```

Imports are from `androidx.appfunctions`. KDoc `@param` and `@return` supply agent metadata.
KSP generates the concrete service, its `FUNCTION_ID_*` constants, inventory and
`assets/proactive_app_functions.xml`. Function IDs contain the annotated base class's qualified name
and `#method_name`. Runtime supplies `assets/app_functions_schema.xsd`. Do not write generated files
or invent inventory/invoker implementations in source control.

An omitted optional non-null primitive is filled with a zero/false value by the rc01 runtime
(`AppFunctionDataParameterExtractor.unsafeGetParameterValue`); the Kotlin default expression is not
used by the generated dispatcher. To preserve a 45-minute default, declare `Int? = null` and apply
`value ?: 45` in the function. Device tests verify omitted values through actual platform execution.

## Manifest and app metadata

Register the generated service, exported with `android.permission.BIND_APP_FUNCTION_SERVICE` and
action `android.app.appfunctions.AppFunctionService`. Its properties are:

- `android.app.appfunctions.schema` → `app_functions_schema.xsd`
- `android.app.appfunctions.v2` → `proactive_app_functions.xml`

The application property `android.app.appfunctions.app_metadata` references a resource XML with
root `AppFunctionAppMetadata` and `instructions`/`displayDescription` attributes in the res-auto
namespace. The rc01 parser reads instructions literally; use an inline instruction rather than a
string-resource reference. displayDescription supports a localized string resource.
The service is disabled by a resource below API 36, avoiding an unavailable platform superclass
on the app's API 34/35 baseline. No legacy sidecar service is registered.

## Verification on API 37

```text
adb shell cmd app_function list-app-functions --package ai.lifemanager.escalator
adb shell cmd app_function execute-app-function --package ai.lifemanager.escalator --function <generated-id> --parameters '{}' --timeout-duration 5
```

Indexing is asynchronous after APK installation. The first command eventually lists all four IDs;
the second rejects missing required arguments with error code 1001 before any backend request.
UiAutomation.executeShellCommand tokenizes arguments directly: pass `--parameters {}` there,
without shell quote characters. Instrumented tests also query AppFunctionManager.searchAppFunctions,
build AppFunctionData from returned parameter/component metadata and execute through the real service.
The HTTP client is injected for these tests; they never contact Gemini or record audio.

Sources: [Android integration](https://developer.android.com/ai/appfunctions/add-appfunctions),
[release notes](https://developer.android.com/jetpack/androidx/releases/appfunctions),
[KSP 2.3.13](https://github.com/google/ksp/releases/tag/2.3.13), and the corresponding source JARs
from Google Maven. System discovery/execution is verified; selection of these tools by a particular
external assistant is a separate integration and is not implied by registration.
