package com.wittrplayer.app.di

import com.wittrplayer.app.service.SignOff
import com.wittrplayer.app.service.RecordedSignOff
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The sound after playback has finished: the recording that the app was built with, or else the phone's voice. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SignOffModule {
    @Binds abstract fun signOff(impl: RecordedSignOff): SignOff
}
