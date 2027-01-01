package app.lyfra.core.model

/** This app's own package id(s), so its screen time is never counted as yours. Set at startup. */
object OwnApp {
    @Volatile var ids: Set<String> = setOf("app.lyfra")
}
