package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.EntityService
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.cards.PictureCardsLogic
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.ParityVectors
import com.istvanmakary.homatic.core.support.XcstringsLocalizer
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.File
import java.time.Duration
import java.time.Instant

/** Runs `fixtures/parity/{format,icons,markdown,picture}.json` (the same files the Swift `ParityFormatTests` run). */
class ParityFormatTest {
    private fun run(c: ParityVectors.Case, body: () -> JSON?): JSON? = c.run {
        if (c.locale == "en") L10n.localizer = XcstringsLocalizer("en")
        body()
    }

    private fun color(c: Rgba?): JSON? = json(c?.hex)

    private fun format(c: ParityVectors.Case): JSON? {
        val i = c.input
        val entities = c.entities
        val e by lazy { entities.getValue(i["entity"].string!!) }
        return when (c.fn) {
            "stateText" -> json(Format.stateText(e, i["state"].string))
            "numberText" -> json(Format.numberText(i["n"].double!!, i["raw"].string!!, i["precision"].int))
            "stateWord" -> json(Format.stateWord(i["s"].string!!))
            "humanize" -> json(Format.humanize(i["s"].string!!))
            "attributeText" -> json(Format.attributeText(e, i["key"].string!!))
            "tileSecondary" -> json(Format.tileSecondary(e))
            "isActive" -> json(Format.isActive(e))
            "tintsCard" -> json(Format.tintsCard(e))
            "domainColor" -> color(Format.domainColor(e))
            "stateColor" -> color(Format.stateColor(e, i["config"].string))
            "badgeColor" -> color(Format.badgeColor(e, i["config"].string))
            "domainColorWhenOn" -> color(Format.domainColorWhenOn(e))
            "namedColor" -> color(Format.namedColor(i["name"].string!!))
            "relative" -> json(Format.relative(Instant.parse(i["iso"].string!!)))
            "relativeOffset" -> json(Format.relative(c.now.plus(Duration.ofNanos((i["seconds"].double!! * 1e9).toLong()))))
            "isoEpoch" -> json(Iso8601.parse(i["s"].string!!)?.epochSecond)
            "deepLinkURL" -> json(DeepLink.entity(i["id"].string!!))
            "deepLinkEntityID" -> json(DeepLink.entityID(i["url"].string!!))
            "serviceToggle" -> json(EntityService.toggle(i["domain"].string!!, i["state"].string!!).let { "${it.domain}.${it.service}" })
            "serviceTurnOn" -> json(EntityService.turnOn(i["domain"].string!!)?.let { "${it.domain}.${it.service}" })
            "serviceTurnOff" -> json(EntityService.turnOff(i["domain"].string!!)?.let { "${it.domain}.${it.service}" })
            "serviceSensitive" -> json(EntityService.isSensitive(EntityService.Call(i["domain"].string!!, i["service"].string!!), i["state"].string))
            "activityState" -> {
                val s = EntityActivityState.of(e, c.now) // the icon symbol is platform specific: not compared
                json(mapOf("stateText" to s.stateText, "detail" to s.detail, "progress" to s.progress, "endDate" to s.endDate?.toString(), "active" to s.active))
            }
            else -> error("unknown fn ${c.fn}")
        }
    }

    private fun icons(c: ParityVectors.Case): JSON? = when (c.fn) {
        "mdiCodepoint" -> json(mdi.codepoint(c.input["name"].string))
        else -> error("unknown fn ${c.fn}")
    }

    private val mdi by lazy { MdiCodepoints.parse(File(System.getProperty("homatic.pluginResources"), "mdi-codepoints.json").inputStream()) }

    private fun shape(b: MarkdownBlock): String = when (b) {
        is MarkdownBlock.Paragraph -> "p:" + b.lines.joinToString("|")
        is MarkdownBlock.Heading -> "h${b.level}:${b.text}"
        is MarkdownBlock.Quote -> "q:" + b.lines.joinToString("|")
        MarkdownBlock.Rule -> "hr"
        is MarkdownBlock.Table -> "t:" + b.header.joinToString(",") + "/" + b.rows.joinToString(";") { it.joinToString(",") }
    }

    private fun markdown(c: ParityVectors.Case): JSON? {
        val i = c.input
        val lines = i["lines"].array?.map { it.string!! }
        return when (c.fn) {
            "parse" -> json(MarkdownBlock.parse(i["source"].string!!).map(::shape))
            "tableAlign" -> json((MarkdownBlock.parse(i["source"].string!!).first { it is MarkdownBlock.Table } as MarkdownBlock.Table).align.map { it.name.lowercase() })
            "inlineText" -> json(MarkdownBlock.plainText(MarkdownBlock.inline(lines!!)))
            "inlineRuns" -> json(MarkdownBlock.inline(lines!!).map { s ->
                val f = listOfNotNull("b".takeIf { s.bold }, "i".takeIf { s.italic }, "c".takeIf { s.code }, "s".takeIf { s.strike }, "m".takeIf { s.small })
                val m = mutableMapOf<String, Any?>("t" to s.text, "f" to f.joinToString(""))
                s.link?.let { m["l"] = it }
                m
            })
            else -> error("unknown fn ${c.fn}")
        }
    }

    private fun area(name: String, eval: (ParityVectors.Case) -> JSON?): List<DynamicTest> =
        ParityVectors.load(name).cases.map { c ->
            DynamicTest.dynamicTest("$name: ${c.name}") {
                val actual = run(c) { eval(c) }
                check(ParityVectors.equal(actual, c.expected, c.tolerance)) { "${c.fn}: expected ${c.expected} but was $actual" }
            }
        }

    @TestFactory fun format() = area("format", ::format)
    @TestFactory fun icons() = area("icons", ::icons)
    @TestFactory fun markdown() = area("markdown", ::markdown)

    private fun picture(c: ParityVectors.Case): JSON? = when (c.fn) {
        "transform" -> PictureCardsLogic.transform(c.input["style"]).let { t ->
            json(mapOf("sx" to t.sx, "sy" to t.sy, "tx" to t.tx, "ty" to t.ty, "dx" to t.dx, "dy" to t.dy))
        }
        else -> error("unknown fn ${c.fn}")
    }

    @TestFactory fun picture() = area("picture", ::picture)
}
