/*
 * Nextcloud Talk - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alain Lauzon
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.nextcloud.talk.activities

import android.app.Application
import com.nextcloud.talk.call.LocalStateBroadcaster
import com.nextcloud.talk.services.CallForegroundService
import com.nextcloud.talk.signaling.SignalingMessageReceiver
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies that [CallForegroundService.addCallParticipant] passes the live [StateFlow] from
 * [ParticipantHandler.uiState] to [LocalStateBroadcaster.handleCallParticipantAdded], so
 * [com.nextcloud.talk.call.LocalStateBroadcasterNoMcu] observes ICE state transitions once the
 * data channel becomes ready.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class CallActivityAddParticipantTest {

    private val mockLocalStateBroadcaster: LocalStateBroadcaster = mock()
    private val mockSignalingMessageReceiver: SignalingMessageReceiver = mock()
    private lateinit var service: CallForegroundService

    @Before
    fun setUp() {
        service = Robolectric.buildService(CallForegroundService::class.java).create().get()
        service.callViewModel.baseUrl = "https://test.example.com"
        service.callViewModel.roomToken = "testRoom"
        service.localStateBroadcaster = mockLocalStateBroadcaster
        service.signalingMessageReceiver = mockSignalingMessageReceiver
        service.hasExternalSignalingServer = true
    }

    @After
    fun tearDown() {
        service.onDestroy()
    }

    @Test
    fun `addCallParticipant passes the live StateFlow to handleCallParticipantAdded`() {
        val sessionId = "robolectric-session-1"

        service.addCallParticipant(sessionId)

        val captor = argumentCaptor<StateFlow<ParticipantUiState>>()
        verify(mockLocalStateBroadcaster).handleCallParticipantAdded(captor.capture())

        assertSame(
            "Expected the live ParticipantHandler.uiState StateFlow, got a different object",
            service.callViewModel.getParticipant(sessionId)!!.uiState,
            captor.firstValue
        )
    }
}
