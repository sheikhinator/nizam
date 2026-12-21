package com.sheikhinator.seal.ai

/** One tag the AI can give, with the phrases it is matched against. */
class TagDef(val label: String, vararg val prompts: String)

/** A family of tags. In a single-pick group only the best one is kept. */
class TagGroup(val name: String, val single: Boolean, val tags: List<TagDef>)

/** The tag vocabulary. All about adults; nothing about age or young people, on purpose. */
object TagVocab {
    val groups = listOf(
        TagGroup("Scene", true, listOf(
            TagDef("Bedroom", "a photo taken in a bedroom", "a bed with sheets and pillows"),
            TagDef("Bathroom", "a photo taken in a bathroom"),
            TagDef("Shower", "a person in a shower", "a shower with running water"),
            TagDef("Pool", "a swimming pool"),
            TagDef("Beach", "a photo taken at the beach", "sand and sea"),
            TagDef("Outdoors", "a photo taken outdoors in nature"),
            TagDef("Car", "a photo taken inside a car"),
            TagDef("Hotel", "a hotel room"),
            TagDef("Living room", "a living room with a sofa"),
            TagDef("Kitchen", "a kitchen"),
            TagDef("Studio", "a photo studio with a plain backdrop"),
            TagDef("Club", "a nightclub or party with lights"),
        )),
        TagGroup("People", true, listOf(
            TagDef("Solo woman", "a photo of one adult woman alone"),
            TagDef("Solo man", "a photo of one adult man alone"),
            TagDef("Couple", "a photo of an adult couple together"),
            TagDef("Group", "a photo of a group of adults"),
        )),
        TagGroup("Outfit", false, listOf(
            TagDef("Nude", "a photo of a nude adult", "a naked adult body"),
            TagDef("Topless", "a topless adult"),
            TagDef("Lingerie", "an adult wearing lingerie", "lace underwear"),
            TagDef("Bikini", "an adult wearing a bikini"),
            TagDef("Swimwear", "an adult wearing a swimsuit"),
            TagDef("Dress", "an adult wearing a dress"),
            TagDef("Stockings", "an adult wearing stockings"),
            TagDef("Heels", "high heels"),
            TagDef("Leather", "an adult wearing leather clothes"),
            TagDef("Costume", "an adult wearing a costume"),
            TagDef("Casual", "an adult in casual everyday clothes"),
        )),
        TagGroup("Action", false, listOf(
            TagDef("Kissing", "two adults kissing"),
            TagDef("Cuddling", "two adults cuddling in bed"),
            TagDef("Intimate", "an intimate moment between two adults"),
            TagDef("Explicit", "explicit adult sex", "an explicit adult sex scene"),
            TagDef("Oral", "explicit adult oral sex"),
            TagDef("Solo play", "an adult touching themselves"),
            TagDef("Massage", "an adult getting a massage"),
            TagDef("Dancing", "an adult dancing"),
            TagDef("Posing", "an adult posing for the camera"),
            TagDef("Selfie", "a selfie taken with a phone"),
            TagDef("Mirror selfie", "a mirror selfie"),
        )),
        TagGroup("Look", false, listOf(
            TagDef("Close-up", "an extreme close-up photo"),
            TagDef("POV", "a first person point of view photo"),
            TagDef("Low light", "a dark photo taken in low light"),
            TagDef("Black and white", "a black and white photo"),
            TagDef("Pro shoot", "a professional photoshoot with studio lighting"),
            TagDef("Amateur", "an amateur phone photo"),
        )),
    )

    /** A plain phrase every tag must beat to count. */
    const val BASELINE = "a photo"
}
