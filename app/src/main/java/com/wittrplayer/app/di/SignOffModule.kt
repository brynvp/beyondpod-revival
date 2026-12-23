package com.wittrplayer.app.di

import com.wittrplayer.app.service.SignOff
import com.wittrplayer.app.service.SpokenSignOff
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The sound after playback has finished. Bind a recorded clip here instead of text-to-speech. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SignOffModule {
    @Binds abstract fun signOff(impl: SpokenSignOff): SignOff
}
