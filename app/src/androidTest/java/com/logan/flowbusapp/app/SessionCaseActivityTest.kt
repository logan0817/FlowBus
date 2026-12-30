package com.logan.flowbusapp.app

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.logan.flowbusapp.R
import com.logan.flowbusapp.SessionCaseActivity
import com.logan.flowbusapp.testutil.ShellLaunchedActivityRule
import com.logan.flowbusapp.testutil.recreateCurrentActivity
import com.logan.flowbusapp.testutil.stableScrollTo
import com.logan.flowbusapp.testutil.targetString
import com.logan.flowbusapp.testutil.waitForTextContaining
import org.hamcrest.Matchers.not
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionCaseActivityTest {
    @get:Rule
    val rule = ShellLaunchedActivityRule(SessionCaseActivity::class.java)

    @Test
    fun roomsAreIsolatedAndOnlyTheReopenedSessionResets() {
        fun count(id: Int, n: Int) {
            onView(withId(id)).check(matches(withText(targetString(R.string.room_received, n))))
        }
        onView(withId(R.id.sendA)).perform(stableScrollTo(), click(), click())
        count(R.id.roomCountA, 2)
        count(R.id.roomCountB, 0)
        onView(withId(R.id.toggleA)).perform(stableScrollTo(), click())
        onView(isRoot()).perform(waitForTextContaining(R.id.roomCountA, targetString(R.string.room_closed)))
        onView(withId(R.id.sendA)).check(matches(not(isEnabled())))
        onView(withId(R.id.sendB)).perform(stableScrollTo(), click())
        onView(isRoot()).perform(recreateCurrentActivity(SessionCaseActivity::class.java))
        onView(withId(R.id.roomCountA)).check(matches(withText(R.string.room_closed)))
        onView(withId(R.id.toggleA)).perform(stableScrollTo(), click())
        count(R.id.roomCountA, 0)
        onView(withId(R.id.sendA)).perform(stableScrollTo(), click())
        count(R.id.roomCountA, 1)
        count(R.id.roomCountB, 1)
    }
}
