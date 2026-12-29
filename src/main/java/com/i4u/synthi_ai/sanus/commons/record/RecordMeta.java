package com.i4u.synthi_ai.sanus.commons.record;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Metadata any element can carry on top of its business fields. Author, dates, revision and history are not here:
 * {@link RecordStore} fills them in, a caller cannot choose them.
 *
 * @param reference  readable reference, unique by element type
 * @param slug       short name for a web address
 * @param status     lifecycle state, see {@code Flow}
 * @param effectiveFrom start of validity, distinct from the recording date
 * @param attributes fields defined in configuration, already checked by {@code Catalog}
 * @param derived    computed values, kept for search; always recomputable
 */
public record RecordMeta(String reference, String slug, String status, Instant effectiveFrom, Instant effectiveTo, List<ExternalId> externalIds, Ownership ownership,
                         Classification classification, Localization localization, Provenance provenance, Compliance compliance, Integrity integrity,
                         List<Relation> relations, Map<String, Object> attributes, Map<String, Object> derived) {

    public enum Visibility {PRIVATE, ORGANIZATION, TENANT, PUBLIC}

    /** Sensitivity, from lowest to highest. */
    public enum DataClass {PUBLIC, INTERNAL, PERSONAL, HEALTH, SECRET}

    /** Number given by another system. */
    public record ExternalId(String system, String value, String type, String issuer, String country, LocalDate from, LocalDate to, boolean verified) {
    }

    /** {@code readers}: roles or people admitted on top of the visibility. */
    public record Ownership(String ownerId, String organizationOid, String facilityId, String tenantId, Visibility visibility, Set<String> readers, Set<String> writers) {

        public static final Ownership NONE = new Ownership(null, null, null, null, null, null, null);

        public Ownership {
            visibility = visibility == null ? Visibility.PRIVATE : visibility;
            readers = readers == null ? Set.of() : readers;
            writers = writers == null ? Set.of() : writers;
        }
    }

    public record Classification(Set<String> categories, Set<String> tags, Map<String, String> labels, Integer priority) {

        public static final Classification NONE = new Classification(null, null, null, null);

        public Classification {
            categories = categories == null ? Set.of() : categories;
            tags = tags == null ? Set.of() : tags;
            labels = labels == null ? Map.of() : labels;
        }
    }

    /** {@code translations}: field, then language, then text. */
    public record Localization(String language, String country, String timeZone, String currency, Map<String, Map<String, String>> translations) {

        public static final Localization NONE = new Localization(null, null, null, null, null);

        public Localization {
            translations = translations == null ? Map.of() : translations;
        }
    }

    /**
     * @param declaredBy  body that supplied the data, distinct from the account that entered it
     * @param verifiedBy  who checked it, with {@code verifiedAt} and the method
     * @param importBatch import batch, to correct or undo it as a whole
     */
    public record Provenance(String source, String channel, String declaredBy, Instant collectedAt, String importBatch, String sourceRecordId, String correlationId,
                             String traceId, String verifiedBy, Instant verifiedAt, String verificationMethod, String software) {

        public static final Provenance NONE = new Provenance(null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * @param legalBasis legal basis of the processing
     * @param consentId  consent that allows it, when one is needed
     * @param purgeAt    erasure date; {@code legalHold} suspends it
     */
    public record Compliance(DataClass dataClass, String legalBasis, Set<String> purposes, String consentId, String retentionPolicy, Instant purgeAt, boolean legalHold,
                             String legalHoldReason, String residencyCountry) {

        /** Without indication, data is treated as personal. */
        public static final Compliance NONE = new Compliance(null, null, null, null, null, null, false, null, null);

        public Compliance {
            dataClass = dataClass == null ? DataClass.PERSONAL : dataClass;
            purposes = purposes == null ? Set.of() : purposes;
            if (legalHold && (legalHoldReason == null || legalHoldReason.isBlank())) {
                throw new IllegalArgumentException("A legal hold needs a reason");
            }
        }
    }

    /** Signature made outside the service. {@link RecordStore} computes the checksum of each revision. */
    public record Integrity(String signature, String algorithm, String keyId, String signedBy, Instant signedAt, String proofUri) {

        public static final Integrity NONE = new Integrity(null, null, null, null, null, null);
    }

    public record Relation(String type, String element, String targetId, Instant from, Instant to, Map<String, String> properties) {

        public Relation {
            if (type == null || element == null || targetId == null) {
                throw new IllegalArgumentException("A relation needs a type, an element and a target");
            }
            properties = properties == null ? Map.of() : properties;
        }
    }

    public RecordMeta {
        externalIds = externalIds == null ? List.of() : externalIds;
        ownership = ownership == null ? Ownership.NONE : ownership;
        classification = classification == null ? Classification.NONE : classification;
        localization = localization == null ? Localization.NONE : localization;
        provenance = provenance == null ? Provenance.NONE : provenance;
        compliance = compliance == null ? Compliance.NONE : compliance;
        integrity = integrity == null ? Integrity.NONE : integrity;
        relations = relations == null ? List.of() : relations;
        attributes = attributes == null ? Map.of() : attributes;
        derived = derived == null ? Map.of() : derived;
        if (effectiveFrom != null && effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("Validity ends before it starts");
        }
    }

    public static RecordMeta of(String status, Ownership ownership, Compliance compliance) {
        return new RecordMeta(null, null, status, null, null, null, ownership, null, null, null, compliance, null, null, null, null);
    }

    public RecordMeta withStatus(String next) {
        return new RecordMeta(reference, slug, next, effectiveFrom, effectiveTo, externalIds, ownership, classification, localization, provenance, compliance, integrity,
                relations, attributes, derived);
    }

    public boolean effectiveAt(Instant at) {
        return (effectiveFrom == null || !at.isBefore(effectiveFrom)) && (effectiveTo == null || at.isBefore(effectiveTo));
    }
}
