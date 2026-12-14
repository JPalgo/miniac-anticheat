allprojects {
    group = "io.github.jpalgo"
    // CI overrides this on release tags: ./gradlew build -PreleaseVersion=1.2.3
    version = providers.gradleProperty("releaseVersion").getOrElse("1.0.0")
}
