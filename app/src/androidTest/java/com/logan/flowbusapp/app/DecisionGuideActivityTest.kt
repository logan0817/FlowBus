package com.logan.flowbusapp.app

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.logan.flowbusapp.DecisionGuideActivity
import com.logan.flowbusapp.R
import com.logan.flowbusapp.testutil.ShellLaunchedActivityRule
import com.logan.flowbusapp.testutil.recreateCurrentActivity
import com.logan.flowbusapp.testutil.stableScrollTo
import com.logan.flowbusapp.testutil.targetString
import com.logan.flowbusapp.testutil.waitForTextContaining
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DecisionGuideActivityTest {
    @get:Rule
    val rule = ShellLaunchedActivityRule(DecisionGuideActivity::class.java)

    @Test
    fun kotlinJavaAndComposeReceiveOncePerClickAcrossRecompositionAndRecreation() {
        fun sendAndCheck(n: Int) {
            onView(isRoot()).perform(waitForTextContaining(R.id.guideReady, targetString(R.string.guide_ready)))
            onView(withId(R.id.notifyAllListeners)).perform(stableScrollTo(), click())
            fun checkCount(viewId: Int, language: Int) {
                val expected = targetString(R.string.guide_count, targetString(language), n)
                onView(isRoot()).perform(waitForTextContaining(viewId, expected))
                onView(withId(viewId)).check(matches(withText(expected)))
            }
            checkCount(R.id.kotlinCount, R.string.guide_kotlin)
            checkCount(R.id.javaCount, R.string.guide_java)
            checkCount(R.id.composeCount, R.string.guide_compose)
        }
        sendAndCheck(1)
        sendAndCheck(2)
        onView(isRoot()).perform(recreateCurrentActivity(DecisionGuideActivity::class.java))
        sendAndCheck(1)
    }
}
