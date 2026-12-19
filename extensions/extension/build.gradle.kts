extension {
    name = "extensions/extension.mpe"
}

android {
    namespace = "app.morphe.ytmconnect.extension"
    compileSdk = 34
}

repositories {
    google()
    mavenCentral()
}

dependencies {
    implementation("androidx.media:media:1.7.0")
}