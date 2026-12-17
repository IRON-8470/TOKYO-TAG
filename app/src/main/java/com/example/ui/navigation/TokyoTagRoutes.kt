package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
object HomeRoute

@Serializable
object HistoryRoute

@Serializable
object SettingsRoute

@Serializable
object CreateGameRoute

@Serializable
object JoinGameRoute

@Serializable
data class LobbyRoute(val gameId: String)

@Serializable
data class ActiveGameRoute(val gameId: String)

@Serializable
data class GameResultRoute(val gameId: String)

@Serializable
data class GameDetailRoute(val gameId: String)
