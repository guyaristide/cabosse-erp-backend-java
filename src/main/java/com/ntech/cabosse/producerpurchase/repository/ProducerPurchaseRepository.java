package com.ntech.cabosse.producerpurchase.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.ntech.cabosse.producerpurchase.entity.ProducerPurchaseEntity;
import com.ntech.cabosse.shared.persistence.TenantMongoDatabaseProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import com.ntech.cabosse.shared.api.SortFields;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@ApplicationScoped
public class ProducerPurchaseRepository {

    public static final String COLLECTION = "producer_purchases";

    @Inject TenantMongoDatabaseProvider tenantDb;

    private MongoCollection<ProducerPurchaseEntity> coll() {
        return tenantDb.collection(COLLECTION, ProducerPurchaseEntity.class);
    }

    private Bson searchFilter(String q, UUID campaignId, UUID memberId) {
        List<Bson> filters = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            String escaped = Pattern.quote(q.trim());
            filters.add(Filters.or(
                    Filters.regex("ref", escaped, "i"),
                    Filters.regex("producerName", escaped, "i"),
                    Filters.regex("producerCode", escaped, "i"),
                    Filters.regex("producerExternalCode", escaped, "i"),
                    // Le numéro du reçu officiel remis au producteur : c'est
                    // celui que porte le fichier de traçabilité et celui que
                    // l'on cite dans un litige (signalé le 12/09/2026, une
                    // recherche sur ce numéro ne rendait rien).
                    Filters.regex("officialReceiptRef", escaped, "i"),
                    Filters.regex("deliveryRef", escaped, "i")));
        }
        if (campaignId != null) filters.add(Filters.eq("campaignId", campaignId));
        if (memberId != null) filters.add(Filters.eq("memberId", memberId));
        return filters.isEmpty() ? new Document() : Filters.and(filters);
    }

    public long countSearch(String q, UUID campaignId, UUID memberId) {
        return coll().countDocuments(searchFilter(q, campaignId, memberId));
    }

    /**
     * Les colonnes sur lesquelles l'écran accepte de trier.
     *
     * <p>Chacune est indexée ou porte un nombre de documents borné par
     * la campagne : trier sur un champ libre reviendrait à parcourir
     * toute la collection à chaque clic d'en-tête.</p>
     */
    public static final SortFields SORTABLE = SortFields.defaultSort("date", false)
            .on("date")
            .on("ref")
            .on("weightKg")
            .on("amount")
            .on("counterparty", "delegateName")
            .build();

    public List<ProducerPurchaseEntity> search(String q, UUID campaignId, UUID memberId,
                                               int skip, int limit) {
        return search(q, campaignId, memberId, skip, limit, SORTABLE.resolve(null));
    }

    public List<ProducerPurchaseEntity> search(String q, UUID campaignId, UUID memberId,
                                               int skip, int limit, SortFields.Sort sort) {
        // Le second critère départage à valeur égale : sans lui, deux
        // reçus du même jour changent de place d'une page à l'autre et
        // l'un d'eux se voit deux fois.
        Document order = sort.toDocument();
        if (!order.containsKey("ref")) order.append("ref", sort.ascending() ? 1 : -1);
        return coll().find(searchFilter(q, campaignId, memberId))
                .sort(order)
                .skip(skip).limit(limit)
                .into(new ArrayList<>());
    }

    /** Les livraisons en attente du comptable, la plus ancienne d'abord. */
    public List<ProducerPurchaseEntity> listPendingAccounting(int skip, int limit) {
        return coll().find(Filters.and(
                        Filters.eq("accountingStatus", "PENDING"), notCancelled()))
                .sort(new Document("date", 1).append("createdAt", 1))
                .skip(skip).limit(limit)
                .into(new ArrayList<>());
    }

    public long countPendingAccounting() {
        return coll().countDocuments(Filters.and(
                Filters.eq("accountingStatus", "PENDING"), notCancelled()));
    }

    /**
     * Les reçus actifs d'une journée sur un site, dans l'ordre de saisie :
     * la fiche du jour du magasinier (CE-185) se lit comme le carnet,
     * entrée après entrée, et ses cumuls suivent cet ordre.
     */
    public List<ProducerPurchaseEntity> listByDateAndSite(java.time.LocalDate date,
                                                          UUID siteId, UUID articleId) {
        List<Bson> filters = new ArrayList<>();
        filters.add(Filters.eq("date", date));
        filters.add(notCancelled());
        if (siteId != null) filters.add(Filters.eq("siteId", siteId));
        if (articleId != null) filters.add(Filters.eq("articleId", articleId));
        return coll().find(Filters.and(filters))
                .sort(new Document("createdAt", 1))
                .into(new ArrayList<>());
    }

    /**
     * Les reçus d'une plage de dates, bornes incluses : le registre
     * détaillé du magasin court sur la campagne, pas sur un jour
     * (expert, 14/10/2026).
     */
    public List<ProducerPurchaseEntity> listBetweenAndSite(java.time.LocalDate from,
                                                           java.time.LocalDate to,
                                                           UUID siteId, UUID articleId) {
        List<Bson> filters = new ArrayList<>();
        if (from != null) filters.add(Filters.gte("date", from));
        if (to != null) filters.add(Filters.lte("date", to));
        filters.add(notCancelled());
        if (siteId != null) filters.add(Filters.eq("siteId", siteId));
        if (articleId != null) filters.add(Filters.eq("articleId", articleId));
        return coll().find(Filters.and(filters))
                .sort(new Document("date", 1).append("createdAt", 1))
                .into(new ArrayList<>());
    }

    /** Tous les reçus filtrés (registre / état de synthèse, NEG-01). */
    /** Reçus portés par le compte courant d'un délégué, du plus ancien au plus récent. */
    /**
     * Écarte les reçus contre-passés.
     *
     * <p>Un reçu annulé reste au registre — on ne supprime rien — mais il
     * ne doit peser sur aucun cumul : ni compte courant du délégué, ni
     * reste à payer, ni rapport. Les documents antérieurs au champ n'ont
     * pas de statut : ils sont actifs.</p>
     */
    private static Bson notCancelled() {
        return Filters.or(
                Filters.eq("status", "ACTIVE"),
                Filters.exists("status", false));
    }

    public List<ProducerPurchaseEntity> listByDelegate(UUID delegateSupplierId, UUID campaignId) {
        List<Bson> filters = new ArrayList<>();
        filters.add(Filters.eq("delegateSupplierId", delegateSupplierId));
        filters.add(notCancelled());
        if (campaignId != null) filters.add(Filters.eq("campaignId", campaignId));
        return coll().find(Filters.and(filters))
                .sort(new Document("date", 1).append("ref", 1))
                .into(new ArrayList<>());
    }

    /** Reçus actifs posés sur un fournisseur apporteur, toutes campagnes, pour son état. */
    public List<ProducerPurchaseEntity> listBySupplier(UUID supplierId) {
        return coll()
                .find(Filters.and(Filters.eq("supplierId", supplierId), notCancelled()))
                .sort(new Document("date", 1))
                .into(new ArrayList<>());
    }

    /** Reçus actifs d'un producteur, toutes campagnes, pour ses cumuls. */
    public List<ProducerPurchaseEntity> listByMember(UUID memberId) {
        return coll()
                .find(Filters.and(Filters.eq("memberId", memberId), notCancelled()))
                .sort(new Document("date", 1))
                .into(new ArrayList<>());
    }

    public List<ProducerPurchaseEntity> listAll(UUID campaignId) {
        return coll().find(Filters.and(searchFilter(null, campaignId, null), notCancelled()))
                .sort(new Document("date", 1)).into(new ArrayList<>());
    }

    /**
     * Reste à payer d'un reçu, exprimé en Mongo : montant dû, moins ce qui
     * a été retenu au titre des crédits, moins ce qui a déjà été versé.
     */
    private static Bson unpaidExpr() {
        return Filters.expr(new Document("$gt", List.of(
                new Document("$subtract", List.of(
                        new Document("$subtract", List.of(
                                new Document("$ifNull", List.of("$amount", 0)),
                                new Document("$ifNull", List.of("$creditImputed", 0)))),
                        new Document("$ifNull", List.of("$amountPaid", 0)))),
                0)));
    }

    /**
     * Livraisons non soldées, du plus ancien au plus récent : c'est
     * l'ordre dans lequel un fournisseur attend d'être payé.
     *
     * @param memberId   producteur bénéficiaire, ou {@code null}
     * @param delegateId délégué bénéficiaire, ou {@code null}
     * @param supplierId fournisseur apporteur bénéficiaire, ou {@code null}
     */
    public List<ProducerPurchaseEntity> listUnpaid(UUID memberId, UUID delegateId,
                                                   UUID supplierId) {
        List<Bson> filters = new ArrayList<>();
        filters.add(unpaidExpr());
        filters.add(notCancelled());
        if (memberId != null) filters.add(Filters.eq("memberId", memberId));
        if (delegateId != null) filters.add(Filters.eq("delegateSupplierId", delegateId));
        if (supplierId != null) filters.add(Filters.eq("supplierId", supplierId));
        // Un reçu porté par un délégué se règle au délégué, pas au
        // producteur : sans ce filtre, la même somme apparaîtrait due deux
        // fois.
        if (memberId != null && delegateId == null) {
            filters.add(Filters.exists("delegateSupplierId", false));
        }
        return coll().find(Filters.and(filters))
                .sort(new Document("date", 1).append("ref", 1))
                .into(new ArrayList<>());
    }

    /** Toutes les livraisons non soldées, tous bénéficiaires confondus. */
    public List<ProducerPurchaseEntity> listAllUnpaid() {
        return coll().find(Filters.and(unpaidExpr(), notCancelled()))
                .sort(new Document("date", 1).append("ref", 1))
                .into(new ArrayList<>());
    }

    /**
     * Impute un règlement sur un reçu, sans jamais dépasser ce qui reste
     * dû. La condition est évaluée par Mongo dans la même opération que
     * l'incrément : deux règlements concurrents ne peuvent pas payer deux
     * fois la même livraison.
     *
     * @return {@code true} si le règlement a été appliqué
     */
    /**
     * Rattache un reçu à une campagne, à condition qu'il n'en ait pas.
     *
     * <p>La condition est évaluée par la base : deux rattrapages
     * concurrents ne peuvent pas se succéder en silence, et le second
     * apprend qu'il est arrivé après. Écraser une campagne déjà posée
     * déplacerait un reçu d'un exercice à l'autre, ce qu'aucun geste de
     * correction ne doit pouvoir faire sans le dire.</p>
     */
    public boolean setCampaign(UUID id, UUID campaignId) {
        var result = coll().updateOne(
                Filters.and(
                        Filters.eq("_id", id),
                        Filters.or(Filters.exists("campaignId", false),
                                Filters.eq("campaignId", null))),
                com.mongodb.client.model.Updates.combine(
                        com.mongodb.client.model.Updates.set("campaignId", campaignId),
                        com.mongodb.client.model.Updates.set("updatedAt", java.time.Instant.now())));
        return result.getModifiedCount() > 0;
    }

    /** Pose le nombre de sacs d'un reçu qui n'en a pas ; jamais par-dessus un nombre posé. */
    public boolean setBags(UUID id, int nbSacs) {
        var result = coll().updateOne(
                Filters.and(
                        Filters.eq("_id", id),
                        Filters.or(Filters.exists("nbSacs", false), Filters.eq("nbSacs", null))),
                com.mongodb.client.model.Updates.combine(
                        com.mongodb.client.model.Updates.set("nbSacs", nbSacs),
                        com.mongodb.client.model.Updates.set("updatedAt", java.time.Instant.now())));
        return result.getModifiedCount() > 0;
    }

    public boolean tryPay(UUID id, java.math.BigDecimal amount) {
        var result = coll().updateOne(
                Filters.and(
                        Filters.eq("_id", id),
                        Filters.expr(new Document("$lte", List.of(
                                new Document("$add", List.of(
                                        new Document("$ifNull", List.of("$amountPaid", 0)),
                                        amount)),
                                new Document("$subtract", List.of(
                                        new Document("$ifNull", List.of("$amount", 0)),
                                        new Document("$ifNull", List.of("$creditImputed", 0)))))))),
                com.mongodb.client.model.Updates.combine(
                        com.mongodb.client.model.Updates.inc("amountPaid", amount),
                        com.mongodb.client.model.Updates.set("updatedAt", java.time.Instant.now())));
        return result.getModifiedCount() > 0;
    }

    /** Compensation d'un règlement après échec d'une étape ultérieure. */
    public void unpay(UUID id, java.math.BigDecimal amount) {
        coll().updateOne(Filters.eq("_id", id),
                com.mongodb.client.model.Updates.inc("amountPaid", amount.negate()));
    }

    public Optional<ProducerPurchaseEntity> findById(UUID id) {
        return Optional.ofNullable(coll().find(Filters.eq("_id", id)).first());
    }

    /**
     * Les sacs entrés avant une date, sur un couple (site, article).
     *
     * <p>Le magasin se tient en sacs, et le stock ne les suit pas : son
     * compte se reconstitue en sommant ce que les documents portent.</p>
     */
    public int sumBagsBefore(java.time.LocalDate date, UUID siteId, UUID articleId) {
        List<Bson> filters = new ArrayList<>();
        filters.add(Filters.lt("date", date));
        filters.add(notCancelled());
        if (siteId != null) filters.add(Filters.eq("siteId", siteId));
        if (articleId != null) filters.add(Filters.eq("articleId", articleId));
        // Agrégation par les builders du driver : convertir le filtre en
        // document à la main perd le registre de codecs, et un UUID ne
        // sait plus s'encoder.
        Document sum = coll().withDocumentClass(Document.class).aggregate(List.of(
                com.mongodb.client.model.Aggregates.match(Filters.and(filters)),
                com.mongodb.client.model.Aggregates.group(null,
                        com.mongodb.client.model.Accumulators.sum("bags", "$nbSacs"))
        ), Document.class).first();
        return sum != null && sum.get("bags") != null ? ((Number) sum.get("bags")).intValue() : 0;
    }

    /**
     * Les reçus nommés, en une requête.
     *
     * <p>Pour une liste qui vient d'ailleurs et veut rattacher à chaque
     * ligne ce que le reçu porte. Un appel par ligne ferait autant
     * d'allers-retours que de lignes affichées.</p>
     */
    public List<ProducerPurchaseEntity> findByIds(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return coll().find(Filters.in("_id", ids)).into(new ArrayList<>());
    }

    /** Livraison portant déjà ce numéro de reçu officiel, s'il y en a une. */
    public Optional<ProducerPurchaseEntity> findByOfficialReceipt(String officialReceiptRef) {
        return Optional.ofNullable(
                coll().find(Filters.eq("officialReceiptRef", officialReceiptRef)).first());
    }

    /** Les livraisons portant ces références internes. */
    public List<ProducerPurchaseEntity> findByRefs(Collection<String> refs) {
        if (refs == null || refs.isEmpty()) return List.of();
        return coll().find(Filters.in("ref", refs)).into(new ArrayList<>());
    }

    public boolean refExists(String ref) {
        return coll().countDocuments(Filters.eq("ref", ref)) > 0;
    }

    /**
     * Appelle des kilos nets du reçu pour un bordereau de sortie, sans
     * jamais dépasser le disponible : update conditionnel atomique, deux
     * chargements simultanés ne peuvent pas sortir deux fois le même
     * reliquat. Rend faux si le disponible ne suffit pas.
     */
    public boolean tryDispatch(UUID id, java.math.BigDecimal netKg) {
        org.bson.types.Decimal128 taken = new org.bson.types.Decimal128(netKg);
        var result = coll().updateOne(
                Filters.and(
                        Filters.eq("_id", id),
                        notCancelled(),
                        Filters.expr(new Document("$lte", java.util.List.of(
                                new Document("$add", java.util.List.of(
                                        new Document("$ifNull", java.util.List.of("$dispatchedKg", 0)),
                                        taken)),
                                new Document("$ifNull", java.util.List.of("$weightKg", 0)))))),
                com.mongodb.client.model.Updates.inc("dispatchedKg", taken));
        return result.getModifiedCount() == 1;
    }

    /** Rend au reçu des kilos appelés, à l'annulation d'un bordereau. */
    public void releaseDispatch(UUID id, java.math.BigDecimal netKg) {
        coll().updateOne(Filters.eq("_id", id),
                com.mongodb.client.model.Updates.inc("dispatchedKg",
                        new org.bson.types.Decimal128(netKg.negate())));
    }

    public void insert(ProducerPurchaseEntity e) { coll().insertOne(e); }

    /**
     * Passe le reçu à CANCELLED, une seule fois.
     *
     * <p>Écriture conditionnée sur l'état d'avant : deux annulations
     * simultanées ne peuvent pas défaire deux fois le stock et l'avance.
     * Un document antérieur au champ n'a pas de statut, d'où le
     * {@code exists false} accepté.</p>
     */
    public boolean tryCancel(UUID id) {
        var result = coll().updateOne(
                Filters.and(
                        Filters.eq("_id", id),
                        Filters.or(
                                Filters.eq("status", "ACTIVE"),
                                Filters.exists("status", false))),
                com.mongodb.client.model.Updates.combine(
                        com.mongodb.client.model.Updates.set("status", "CANCELLED"),
                        com.mongodb.client.model.Updates.set("updatedAt", java.time.Instant.now())));
        return result.getModifiedCount() > 0;
    }

    public void replace(ProducerPurchaseEntity e) { coll().replaceOne(Filters.eq("_id", e.id), e); }

    /**
     * Retire un reçu dont la création n'a pas abouti. Réservé à la
     * compensation : un reçu acquis ne se supprime pas, il se
     * contre-passe.
     */
    public void deleteById(UUID id) { coll().deleteOne(Filters.eq("_id", id)); }
}
