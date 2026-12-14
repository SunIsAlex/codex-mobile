package app.codexmobile

import android.app.Application
import android.content.Context
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.DirectChatRepository
import app.codexmobile.notify.CodexService
import app.codexmobile.notify.Notifier

class CodexApp : Application() {
    lateinit var repo: CodexRepository
        private set

    lateinit var directRepo: DirectChatRepository
        private set

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        repo = CodexRepository(this)
        directRepo = DirectChatRepository(this, repo.settings)
        if (repo.settings.isConfigured()) {
            CodexService.start(this)
        }
    }
}

val Context.codexApp: CodexApp
    get() = applicationContext as CodexApp

val Context.repository: CodexRepository
    get() = codexApp.repo

val Context.directRepository: DirectChatRepository
    get() = codexApp.directRepo
