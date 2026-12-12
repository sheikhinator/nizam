package com.nizam.app

import com.nizam.app.feature.duet.DuetBrain
import org.junit.Assert.assertEquals
import org.junit.Test

/** The quick reply chips must answer what Atlas actually asked. */
class ChipsTest {
    @Test fun optionsGetTheirNamesNotYesNo() {
        val r = """Here's what I can do:

**Option 1: Log a Prayer** – mark today's prayers as done.
**Option 2: Log a Workout** – add your run.
**Option 3: Start a Study Session** – a 25 minute timer.
**Option 4: Add a Diary Entry** – write about today.

Which one should I do?"""
        assertEquals(listOf("Log a Prayer", "Log a Workout", "Start a Study Session", "Add a Diary Entry"), DuetBrain.chipsFor(r))
    }
    @Test fun numberedList() {
        val r = "1. Groq\n2. Gemini\n3. OpenRouter\n\nWhich would you like?"
        assertEquals(listOf("Groq", "Gemini", "OpenRouter"), DuetBrain.chipsFor(r))
    }
    @Test fun shouldIGetsYesNotYet() = assertEquals(listOf("Yes", "Not yet"), DuetBrain.chipsFor("I drafted it. Should I send it to Ali?"))
    @Test fun yesNoQuestion() = assertEquals(listOf("Yes", "No"), DuetBrain.chipsFor("Did you pray Fajr today?"))
    @Test fun openQuestionGetsNone() = assertEquals(emptyList<String>(), DuetBrain.chipsFor("What time should I set it for?"))
    @Test fun whichOneShouldIGetsNoYes() = assertEquals(emptyList<String>(), DuetBrain.chipsFor("Which one should I do?"))
    @Test fun statementGetsNone() = assertEquals(emptyList<String>(), DuetBrain.chipsFor("Done. Your workout is logged."))
}
