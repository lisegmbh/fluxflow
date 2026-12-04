package de.lise.fluxflow.mongo.security.production

import com.mongodb.client.model.Filters.eq
import de.lise.fluxflow.api.step.Status
import de.lise.fluxflow.api.step.StepIdentifier
import de.lise.fluxflow.api.workflow.WorkflowIdentifier
import de.lise.fluxflow.mongo.step.StepDocument
import de.lise.fluxflow.persistence.step.StepData
import de.lise.fluxflow.persistence.step.StepPersistence
import org.assertj.core.api.Assertions.assertThat
import org.bson.Document
import org.bson.types.ObjectId
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.mongodb.core.MongoTemplate
import java.time.LocalDate
import java.util.UUID

abstract class AbstractProductionMongoIsoLocalDateIT {
    @Autowired private lateinit var steps: StepPersistence
    @Autowired private lateinit var host: MongoTemplate

    @BeforeEach fun clearSteps() {
        host.getCollection(host.getCollectionName(StepDocument::class.java)).deleteMany(Document())
    }

    @Test
    fun `host ISO converters persist and restore a LocalDate step`() {
        val original = newStep()

        assertThat(steps.create(original)).isEqualTo(original)

        assertPersistedAndRestored(original)
    }

    @Test
    fun `host ISO LocalDate survives a later step data update`() {
        val original = newStep()
        assertThat(steps.create(original)).isEqualTo(original)
        val loaded = requireNotNull(steps.findForWorkflowAndId(
            WorkflowIdentifier(original.workflowId), StepIdentifier(original.id),
        ))
        assertThat(loaded).isEqualTo(original)
        val updated = loaded.withData(loaded.data + ("description" to "updated"))
        val expected = original.withData(mapOf(
            "scalar" to LocalDate.of(2026, 3, 29), "description" to "updated",
        ))

        assertThat(steps.save(updated)).isEqualTo(expected)

        assertPersistedAndRestored(expected)
    }

    private fun newStep() = StepData(
        ObjectId().toHexString(), UUID.randomUUID().toString(), "iso-date-step", "1",
        mapOf("scalar" to LocalDate.of(2026, 3, 29), "description" to "original"),
        Status.Active, emptyMap(),
    )

    private fun assertPersistedAndRestored(expected: StepData) {
        val collection = host.getCollection(host.getCollectionName(StepDocument::class.java))
        val filter = eq("_id", ObjectId(expected.id))
        val snapshot = requireNotNull(collection.find(filter).first())
        assertThat(snapshot.getEmbedded(listOf("dataEntries", "values"), Document::class.java))
            .containsEntry("scalar", "2026-03-29")
        assertThat(steps.findForWorkflowAndId(
            WorkflowIdentifier(expected.workflowId), StepIdentifier(expected.id),
        )).isEqualTo(expected)
        assertThat(collection.find(filter).first()).isEqualTo(snapshot)
    }
}
