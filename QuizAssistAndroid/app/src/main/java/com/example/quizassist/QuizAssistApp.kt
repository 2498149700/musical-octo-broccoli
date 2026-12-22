package com.example.quizassist

import android.app.Application
import com.example.quizassist.core.matcher.QuestionMatcher
import com.example.quizassist.data.local.AppDatabase

class QuizAssistApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val matcher: QuestionMatcher by lazy { QuestionMatcher(database.questionDao()) }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: QuizAssistApp
            private set
    }
}
