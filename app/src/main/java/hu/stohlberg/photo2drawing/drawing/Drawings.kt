package hu.stohlberg.photo2drawing.drawing

import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.PartKind

/** Picks the drawing layout for the kind of part. */
object Drawings {
    fun sheet(part: Part, title: TitleInfo): Sheet =
        if (part.kind == PartKind.SWEEP) SweepDrawing.sheet(part, title) else RevolveDrawing.sheet(part, title)

    fun trueSize(part: Part): Sheet =
        if (part.kind == PartKind.SWEEP) SweepDrawing.trueSize(part) else RevolveDrawing.trueSize(part)
}
