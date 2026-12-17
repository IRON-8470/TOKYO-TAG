package com.example

import android.app.Application
import com.example.data.firebase.FirebaseAuthGatewayImpl
import com.example.data.firebase.FirestoreGameRepository
import com.example.data.local.TokyoTagDatabase
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.DemoGameRepository
import com.example.data.repository.DualModeGameRepository
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.GameRepository
import com.example.data.repository.LocationRepository
import com.example.domain.model.AppPlayMode
import com.example.domain.model.NotificationPreferences
import com.example.domain.model.PrivacyPreferences
import com.example.service.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database = TokyoTagDatabase.getInstance(application)
    val preferencesDataStore = UserPreferencesDataStore(application)
    val notificationHelper = NotificationHelper(application)
    val locationRepository = LocationRepository(application, database.gpsLogDao())

    @Volatile
    private var latestNotificationPrefs = NotificationPreferences()

    @Volatile
    private var latestPrivacyPrefs = PrivacyPreferences()

    @Volatile
    private var latestPlayMode = AppPlayMode.ONLINE_FIREBASE

    val authGateway: FirebaseAuthGateway = FirebaseAuthGatewayImpl(
        appContext = application,
        preferencesDataStore = preferencesDataStore,
    )

    val demoGameRepository = DemoGameRepository(
        locationRepository = locationRepository,
        notificationHelper = notificationHelper,
        notificationPrefsProvider = { latestNotificationPrefs },
        privacyPrefsProvider = { latestPrivacyPrefs },
    )

    val firestoreGameRepository = FirestoreGameRepository(
        context = application,
        authGateway = authGateway,
        preferencesDataStore = preferencesDataStore,
        locationRepository = locationRepository,
        notificationHelper = notificationHelper,
        notificationPrefsProvider = { latestNotificationPrefs },
    )

    val dualModeRepository = DualModeGameRepository(
        preferencesDataStore = preferencesDataStore,
        demoRepository = demoGameRepository,
        firestoreRepository = firestoreGameRepository,
    )

    val gameRepository: GameRepository
        get() = dualModeRepository

    init {
        notificationHelper.ensureChannels()
        locationRepository.attachBackendSyncGateway(
            gateway = firestoreGameRepository,
            onlineModeProvider = { latestPlayMode == AppPlayMode.ONLINE_FIREBASE },
        )
        scope.launch {
            preferencesDataStore.settingsFlow.collect { state ->
                latestNotificationPrefs = state.notifications
                latestPrivacyPrefs = state.privacy
                latestPlayMode = state.playMode
            }
        }
    }
}

class TokyoTagApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        com.example.ui.map.MapLibreInitializer.ensureInitialized(this)
        container = AppContainer(this)
    }
}
