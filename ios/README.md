# OpenSAB for iOS (experimental)

The root Gradle build produces a static OpenSABKit framework for arm64. SessionPreview
is a main-thread simulation. It submits a start to the shared session owner, waits at
the synthetic link boundary and handles simulated display ownership. It cannot reach
Bluetooth, authentication, storage or a real display. Stop waits asynchronously for
the owner to finish before publishing STOPPED. Detach with observe(null) on teardown.

From the repository root with the usual Android prerequisites, JDK 17 and, for
Apple targets, an Apple silicon Mac with Xcode and an installed simulator runtime:

    ./gradlew :ios:jvmTest
    ./gradlew :ios:iosSimulatorArm64Test :ios:linkDebugFrameworkIosSimulatorArm64 :ios:linkReleaseFrameworkIosArm64

The generated headers under ios/build/bin/*/*Framework/OpenSABKit.framework/Headers
should contain only the preview API and Kotlin interop support. Session and protocol
are implementation dependencies. Neither a simulator run nor device compilation
validates radio or hardware behavior.
