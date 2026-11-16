package com.ntech.cabosse.stock.service;

import com.github.f4b6a3.uuid.UuidCreator;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReturnDocument;
import com.ntech.cabosse.campaign.entity.CampaignEntity;
import com.ntech.cabosse.article.entity.ArticleEntity;
import com.ntech.cabosse.article.entity.ArticleType;
import com.ntech.cabosse.article.repository.ArticleRepository;
import com.ntech.cabosse.shared.api.PageRequest;
import com.ntech.cabosse.shared.api.Pagination;
import com.ntech.cabosse.shared.audit.AuditEventType;
import com.ntech.cabosse.shared.audit.AuditService;
import com.ntech.cabosse.shared.exception.BusinessException;
import com.ntech.cabosse.shared.exception.ErrorCode;
import com.ntech.cabosse.shared.exception.NotFoundException;
import com.ntech.cabosse.shared.i18n.Messages;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.site.entity.SiteEntity;
import com.ntech.cabosse.site.repository.SiteRepository;
import com.ntech.cabosse.stock.dto.MovementInput;
import com.ntech.cabosse.stock.dto.StockItemResponseDto;
import com.ntech.cabosse.stock.entity.MovementKind;
import com.ntech.cabosse.stock.entity.MovementSource;
import com.ntech.cabosse.stock.entity.StockItemEntity;
import com.ntech.cabosse.stock.entity.StockMovementEntity;
import com.ntech.cabosse.stock.repository.StockItemRepository;
import com.ntech.cabosse.stock.repository.StockMovementRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.Decimal128;
import org.eclipse.microprofile.jwt.JsonWebToken;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Cœur du module Stock : applique tout mouvement (entrée, sortie,
 * ajustement, transfert, amorçage) en garantissant le recalcul atomique
 * du CMUP par couple {@code (articleId, siteId)}.
 *
 * <p>Le recalcul du CMUP utilise un <strong>pipeline d'agrégation</strong>
 * MongoDB ({@code findOneAndUpdate} avec étapes {@code $set} référençant
 * les valeurs courantes). Cela rend l'opération indivisible sans
 * nécessiter de transaction multi-document — donc sans replica set.</p>
 *
 * <p>Tous les autres services qui génèrent des mouvements (RD, BC, OF,
 * vente, transfert, inventaire physique) passent par
 * {@link #applyMovement(MovementInput)}.</p>
 */
@ApplicationScoped
public class StockService {

    /**
     * Drapeau v1 — autorise ou non un stock à devenir négatif sur une
     * sortie. Sera lu depuis les settings tenant à terme. Défaut :
     * {@code false} (bloque les sorties qui mettraient le stock dans le
     * rouge). Les {@link MovementKind#ADJUSTMENT} ne sont jamais
     * concernés par ce drapeau (par définition, un comptage peut
     * révéler un déficit qu'il faut acter).
     */
    private static final boolean ALLOW_NEGATIVE_STOCK = false;

    /** Précision du CMUP en BD (4 décimales — suffit pour FCFA). */
    private static final int CMUP_SCALE = 4;

    /** Précision des quantités persistées. */
    private static final int QTY_SCALE = 4;

    /** Précision des montants totaux persistés. */
    private static final int MONEY_SCALE = 4;

    @Inject ArticleRepository articles;
    @Inject SiteRepository sites;
    @Inject StockItemRepository stockItems;
    @Inject StockMovementRepository movements;
    @Inject com.ntech.cabosse.stock.repository.StockCorrectionRepository corrections;
    @Inject com.ntech.cabosse.campaign.service.CampaignResolver campaignResolver;
    @Inject StockMovementRefService refService;
    @Inject AuditService audit;
    @Inject com.ntech.cabosse.accounting.service.AccountingService accounting;
    @Inject com.ntech.cabosse.tenant.service.TenantPreferencesLookup preferencesLookup;
    @Inject TenantContext tenantContext;
    @Inject JsonWebToken jwt;

    private String actor() {
        try { return jwt.getName(); } catch (Exception e) { return null; }
    }

    private int warningPct() {
        return preferencesLookup.current().stockMinWarningPct();
    }

    // ─── Lecture ────────────────────────────────────────────────────

    /** Les noms de site, chargés une fois par appel : une lecture par ligne ferait autant d'allers-retours. */
    private Map<UUID, String> siteNames() {
        Map<UUID, String> out = new HashMap<>();
        for (SiteEntity s : sites.listAll()) out.put(s.id, s.name);
        return out;
    }

    private String siteNameOf(UUID siteId) {
        return siteId == null ? null : sites.findById(siteId).map(s -> s.name).orElse(null);
    }

    public StockItemResponseDto getByArticleAndSite(UUID articleId, UUID siteId) {
        StockItemEntity e = stockItems.findByArticleAndSite(articleId, siteId)
                .orElseThrow(() -> new NotFoundException(
                        Messages.msg("m.stk-no-stock-for-article-site")));
        return StockItemResponseDto.from(e, warningPct(), siteNameOf(e.siteId));
    }

    /** Liste complète, réservée aux exports — l'API de liste passe par {@link #pageBySite}. */
    public List<StockItemResponseDto> listBySite(UUID siteId, String q,
                                                  ArticleType articleType,
                                                  boolean belowThresholdOnly) {
        int pct = warningPct();
        Map<UUID, String> names = siteNames();
        return stockItems.listBySite(siteId, q, articleType, belowThresholdOnly).stream()
                .map(e -> StockItemResponseDto.from(e, pct, names.get(e.siteId)))
                .toList();
    }

    public Pagination<StockItemResponseDto> pageBySite(
            UUID siteId, String q, ArticleType articleType, boolean belowThresholdOnly,
            PageRequest pr) {
        long total = stockItems.countBySite(siteId, q, articleType, belowThresholdOnly);
        int pct = warningPct();
        Map<UUID, String> names = siteNames();
        List<StockItemResponseDto> items = stockItems
                .listBySite(siteId, q, articleType, belowThresholdOnly, pr.skip(), pr.perPage())
                .stream()
                .map(e -> StockItemResponseDto.from(e, pct, names.get(e.siteId)))
                .toList();
        Map<String, String> filters = new HashMap<>();
        if (siteId != null) filters.put("siteId", siteId.toString());
        if (q != null && !q.isBlank()) filters.put("q", q.trim());
        if (articleType != null) filters.put("type", articleType.name());
        if (belowThresholdOnly) filters.put("belowThreshold", "true");
        return Pagination.of(
                total, pr, new String[]{"articleName"}, "asc", filters, items);
    }

    public List<StockItemResponseDto> listByArticle(UUID articleId) {
        int pct = warningPct();
        Map<UUID, String> names = siteNames();
        return stockItems.listByArticle(articleId).stream()
                .map(e -> StockItemResponseDto.from(e, pct, names.get(e.siteId)))
                .toList();
    }

    // ─── Écriture — point d'entrée unique ───────────────────────────

    /**
     * Applique un mouvement de stock et retourne la position
     * <strong>post-mouvement</strong> du couple {@code (article, site)}.
     */
    public StockItemResponseDto applyMovement(MovementInput input) {
        // ── Validations ──
        if (input.articleId() == null) throw new BusinessException(Messages.msg("m.stk-article-required"));
        if (input.siteId() == null) throw new BusinessException(Messages.msg("m.stk-site-required"));
        if (input.kind() == null) throw new BusinessException(Messages.msg("m.stk-movement-kind-required"));
        if (input.quantity() == null) throw new BusinessException(Messages.msg("m.stk-quantity-required"));
        if (input.kind() == MovementKind.ADJUSTMENT
                && (input.reason() == null || input.reason().isBlank())) {
            throw new BusinessException(Messages.msg("m.stk-adjustment-reason-required"));
        }

        ArticleEntity article = loadArticle(input.articleId());
        SiteEntity site = loadSite(input.siteId());

        // Quantité signée selon le type
        BigDecimal signedQty = switch (input.kind()) {
            case IN, OPENING, TRANSFER_IN -> input.quantity().abs();
            case OUT, TRANSFER_OUT -> input.quantity().abs().negate();
            case ADJUSTMENT -> input.quantity(); // déjà signée
        };
        if (signedQty.signum() == 0) {
            throw new BusinessException(Messages.msg("m.stk-nonzero-quantity-required"));
        }

        // OPENING refusé si le couple a déjà un mouvement (un site ne
        // s'amorce qu'une fois — utiliser ADJUSTMENT sinon).
        if (input.kind() == MovementKind.OPENING
                && movements.hasAnyMovement(input.articleId(), input.siteId())) {
            throw new BusinessException(Messages.msg("m.stk-opening-refused-existing-movements"));
        }

        // OUT/TRANSFER_OUT : vérifier la disponibilité si on bloque les
        // négatifs. Le drapeau {@code force} de l'input bypasse ce contrôle
        // — réservé aux contre-passations qui restaurent la cohérence avec
        // la transaction d'origine, quitte à exposer un stock négatif si la
        // marchandise a déjà été consommée ou transférée entre-temps.
        if ((input.kind() == MovementKind.OUT
                || input.kind() == MovementKind.TRANSFER_OUT)
                && !ALLOW_NEGATIVE_STOCK
                && !input.force()) {
            BigDecimal current = stockItems.findByArticleAndSite(input.articleId(), input.siteId())
                    .map(e -> e.quantity)
                    .orElse(BigDecimal.ZERO);
            BigDecimal needed = signedQty.abs();
            if (current.compareTo(needed) < 0) {
                throw new BusinessException(ErrorCode.STOCK_INSUFFICIENT,
                        Messages.msg("m.stk-insufficient",
                                current.toString(), article.unit, needed.toString()));
            }
        }

        // ── Application atomique ──
        boolean isEntry = isEntryKind(input.kind());
        BigDecimal puIn = input.unitPrice() != null
                ? input.unitPrice()
                : BigDecimal.ZERO;

        boolean requireAvailability = (input.kind() == MovementKind.OUT
                || input.kind() == MovementKind.TRANSFER_OUT)
                && !ALLOW_NEGATIVE_STOCK
                && !input.force();
        StockItemEntity updated = isEntry
                ? applyEntryAtomic(article, site, signedQty, puIn, input.replaceCmupWithUnitPrice())
                : applyOutOrAdjustmentAtomic(article, site, signedQty, requireAvailability);

        // ── Journalisation du mouvement ──
        StockMovementEntity mvt = new StockMovementEntity();
        mvt.id = UuidCreator.getTimeOrderedEpoch();
        mvt.ref = refService.next();
        mvt.articleId = article.id;
        mvt.siteId = site.id;
        mvt.articleCode = article.code;
        mvt.articleName = article.name;
        mvt.articleUnit = article.unit;
        mvt.siteName = site.name;
        mvt.kind = input.kind();
        mvt.bags = input.bags();
        mvt.quantitySigned = bounded(signedQty, QTY_SCALE);
        // Le PU mémorisé sur le mvt :
        //   - entrée : PU d'achat fourni
        //   - sortie : CMUP courant snapshoté (= cmupAfter ici car
        //     la sortie ne change pas le CMUP)
        //   - ajustement : null (pas de valorisation propre)
        if (input.kind() == MovementKind.ADJUSTMENT) {
            mvt.unitPrice = null;
        } else if (isEntry) {
            mvt.unitPrice = bounded(puIn, CMUP_SCALE);
        } else {
            mvt.unitPrice = bounded(updated.cmup, CMUP_SCALE);
        }
        mvt.total = (mvt.unitPrice != null)
                ? bounded(signedQty.abs().multiply(mvt.unitPrice), MONEY_SCALE)
                : null;
        mvt.quantityAfter = bounded(updated.quantity, QTY_SCALE);
        mvt.cmupAfter = bounded(updated.cmup, CMUP_SCALE);
        mvt.sourceType = input.sourceType();
        mvt.sourceRef = input.sourceRef();
        mvt.sourceEntityId = input.sourceEntityId();
        mvt.transferId = input.transferId();
        mvt.reason = input.reason();
        mvt.lotRef = input.lotRef();
        mvt.notes = input.notes();
        mvt.actorEmail = actor();
        mvt.occurredAt = input.occurredAt() != null ? input.occurredAt() : Instant.now();
        // Tout le stock passe ici. Le rattachement suit la date d'effet, pas
        // celle de la saisie : un amorçage ou un inventaire rétroactif
        // appartient à la campagne de son effet.
        CampaignEntity campaign = campaignResolver.resolveOptionalForInstant(mvt.occurredAt, null);
        mvt.campaignId = campaign != null ? campaign.id : null;
        mvt.campaignYear = campaign != null ? campaign.campaignYear : null;
        mvt.createdAt = Instant.now();
        // Persisté pour que le rejeu chronologique reproduise la
        // valorisation « par lot » à sa date, pas à son ordre d'arrivée.
        mvt.replacesCmup = (isEntry && input.replaceCmupWithUnitPrice()) ? Boolean.TRUE : null;
        movements.insert(mvt);

        recordMovementAudit(mvt, updated);

        // ── Saisie rétroactive : la valorisation vient d'être calculée à
        // l'ordre d'arrivée alors que des mouvements postérieurs existent.
        // Rejeu chronologique du couple pour que CMUP et instantanés ne
        // dépendent que des dates d'effet, jamais de l'ordre de saisie.
        if (movements.existsLaterThan(article.id, site.id, mvt.occurredAt)) {
            StockItemEntity recomputed = recomputeChronologically(article.id, site.id);
            if (recomputed != null) return StockItemResponseDto.from(recomputed, warningPct(), site.name);
        }
        return StockItemResponseDto.from(updated, warningPct(), site.name);
    }

    // ─── Rejeu chronologique d'un couple (article, site) ────────────

    /**
     * Recalcule quantité et CMUP d'un couple en rejouant tout son journal
     * dans l'ordre {@code (occurredAt, _id)}, avec la formule exacte du
     * pipeline d'entrée, puis réécrit les instantanés de chaque mouvement
     * et la position {@code stock_items}.
     *
     * <p>Concurrence : l'écriture finale est un updateOne conditionné par
     * la {@code version} lue au départ. Un mouvement concurrent la fait
     * échouer et le rejeu repart sur l'état frais — le résultat est
     * déterministe quel que soit l'entrelacement. Le rejeu est complet
     * (pas de reprise depuis un point) : il se répare lui-même si un
     * instantané historique était faux.</p>
     *
     * @return la position recalculée, ou {@code null} si elle n'a pas pu
     *         être écrite après plusieurs tentatives (le journal, lui,
     *         reste correct : un rejeu ultérieur du couple répare tout)
     */
    /**
     * Contre-passe une entrée de stock : sortie miroir, puis neutralisation
     * de la paire et recalcul de la valorisation.
     *
     * <p>Une simple sortie compensatoire ne suffit pas. Elle retire la
     * quantité, mais le coût moyen reste celui qu'a laissé l'entrée
     * annulée : une sortie ne touche jamais au CMUP. En mode « par lot »,
     * où l'entrée écrase le CMUP au lieu de le pondérer, le prix de
     * l'opération annulée resterait purement et simplement en place.</p>
     *
     * <p>Les deux mouvements restent au journal — rien ne s'efface — mais
     * sortent de la valorisation, et le rejeu chronologique retrouve alors
     * exactement l'état d'avant l'opération.</p>
     *
     * @param originalMovementId le mouvement d'entrée à neutraliser
     * @param compensation la sortie miroir à poser
     */
    public void reverseEntry(UUID originalMovementId, MovementInput compensation) {
        applyMovement(compensation);
        StockMovementEntity posted = movements.listBySourceEntity(compensation.sourceEntityId())
                .stream()
                .filter(m -> m.kind == MovementKind.OUT)
                .reduce((first, second) -> second)
                .orElse(null);
        List<UUID> pair = new ArrayList<>();
        pair.add(originalMovementId);
        if (posted != null) pair.add(posted.id);
        movements.excludeFromValuation(pair);
        recomputeChronologically(compensation.articleId(), compensation.siteId());
    }

    private StockItemEntity recomputeChronologically(UUID articleId, UUID siteId) {
        for (int attempt = 0; attempt < 8; attempt++) {
            StockItemEntity item = stockItems.findByArticleAndSite(articleId, siteId)
                    .orElse(null);
            if (item == null) return null;
            long observedVersion = item.version;

            List<StockMovementEntity> journal =
                    movements.listAllChronological(articleId, siteId);

            BigDecimal qty = BigDecimal.ZERO;
            BigDecimal cmup = BigDecimal.ZERO;
            List<StockMovementRepository.ReplayPatch> patches = new ArrayList<>();
            for (StockMovementEntity m : journal) {
                // Une paire contre-passée reste au journal mais ne pèse ni
                // sur la quantité ni sur le coût moyen : le rejeu doit
                // retrouver l'état d'avant l'opération annulée.
                if (Boolean.TRUE.equals(m.excludedFromValuation)) continue;
                BigDecimal signed = m.quantitySigned != null ? m.quantitySigned : BigDecimal.ZERO;
                BigDecimal newQty = qty.add(signed);
                boolean isOut = m.kind == MovementKind.OUT || m.kind == MovementKind.TRANSFER_OUT;
                if (isEntryKind(m.kind)) {
                    BigDecimal pu = m.unitPrice != null ? m.unitPrice : BigDecimal.ZERO;
                    if (Boolean.TRUE.equals(m.replacesCmup)) {
                        cmup = bounded(pu, CMUP_SCALE);
                    } else if (newQty.signum() <= 0) {
                        cmup = BigDecimal.ZERO;
                    } else {
                        // Miroir du pipeline Mongo — $round arrondit au
                        // pair le plus proche, donc HALF_EVEN, pas HALF_UP.
                        cmup = qty.multiply(cmup).add(signed.multiply(pu))
                                .divide(newQty, CMUP_SCALE, RoundingMode.HALF_EVEN);
                    }
                }
                qty = newQty;

                BigDecimal qtyAfter = bounded(qty, QTY_SCALE);
                BigDecimal cmupAfter = bounded(cmup, CMUP_SCALE);
                BigDecimal outPu = isOut ? cmupAfter : m.unitPrice;
                BigDecimal outTotal = isOut
                        ? bounded(signed.abs().multiply(outPu), MONEY_SCALE)
                        : m.total;
                boolean changed = !equalValues(m.quantityAfter, qtyAfter)
                        || !equalValues(m.cmupAfter, cmupAfter)
                        || (isOut && (!equalValues(m.unitPrice, outPu)
                                || !equalValues(m.total, outTotal)));
                if (changed) {
                    patches.add(new StockMovementRepository.ReplayPatch(
                            m.id, qtyAfter, cmupAfter, isOut, outPu, outTotal));
                }
            }

            // Garde-fou d'entrelacement : un mouvement concurrent peut être
            // appliqué au stock mais pas encore journalisé (l'application
            // atomique précède l'insertion du journal). Le rejeu le verrait
            // dans la quantité agrégée mais pas dans le journal, et
            // écrirait une position qui l'efface. Si la somme du journal ne
            // retombe pas sur la quantité observée, on attend et on rejoue.
            if (qty.compareTo(item.quantity != null ? item.quantity : BigDecimal.ZERO) != 0) {
                try {
                    Thread.sleep(10L + (long) (Math.random() * 40));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                continue;
            }
            movements.patchReplaySnapshots(patches);

            var written = stockItems.applyRecomputedValuation(
                    articleId, siteId, observedVersion,
                    bounded(qty, QTY_SCALE), bounded(cmup, CMUP_SCALE));
            if (written.isPresent()) return written.get();

            // Version bougée : un mouvement concurrent est passé — on
            // rejoue sur l'état frais après une courte pause.
            try {
                Thread.sleep(10L + (long) (Math.random() * 40));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        // Improbable (contention soutenue sur un même couple) : le journal
        // est juste, seule la position agrégée n'a pas été réécrite. Le
        // prochain rejeu du couple la réparera. Trace pour investigation.
        org.jboss.logging.Logger.getLogger(StockService.class)
                .warnf("Rejeu CMUP non écrit après 8 tentatives (article=%s, site=%s)",
                        articleId, siteId);
        return null;
    }

    private static boolean equalValues(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) return a == b;
        return a.compareTo(b) == 0;
    }

    private void recordMovementAudit(StockMovementEntity mvt, StockItemEntity item) {
        AuditEventType type = switch (mvt.kind) {
            case OPENING -> AuditEventType.STOCK_OPENING_RECORDED;
            case ADJUSTMENT -> AuditEventType.STOCK_ADJUSTMENT_RECORDED;
            case TRANSFER_OUT, TRANSFER_IN -> AuditEventType.STOCK_TRANSFER_RECORDED;
            default -> AuditEventType.STOCK_MOVEMENT_RECORDED;
        };
        String description = mvt.kind.name() + " " + mvt.articleName
                + " · " + mvt.quantitySigned + " " + mvt.articleUnit
                + " · CMUP après " + (mvt.cmupAfter != null ? mvt.cmupAfter : "—")
                + (mvt.sourceRef != null ? " · source " + mvt.sourceRef : "");
        audit.event(type)
                .actorEmail(actor())
                .target("stock_movement", mvt.id.toString(), mvt.ref)
                .tenant(tenantContext.tenantId(), null)
                .description(description)
                .record();
    }

    // ─── Pipeline d'agrégation : entrée (recalcul CMUP) ─────────────

    /**
     * Applique une entrée (IN / OPENING / TRANSFER_IN) en upsert avec
     * recalcul atomique du CMUP via pipeline d'agrégation. Le serveur
     * Mongo lit lui-même {@code quantity} et {@code cmup} courants,
     * applique la formule {@code (q*c + qi*pi) / (q + qi)}, et écrit
     * le résultat — le tout en une opération indivisible.
     */
    private StockItemEntity applyEntryAtomic(ArticleEntity article, SiteEntity site,
                                              BigDecimal qtyIn, BigDecimal puIn,
                                              boolean replaceCmupWithUnitPrice) {
        Instant now = Instant.now();
        UUID newDocId = UuidCreator.getTimeOrderedEpoch();
        Decimal128 qtyInD = new Decimal128(qtyIn);
        Decimal128 puInD = new Decimal128(puIn);
        Decimal128 zero = new Decimal128(BigDecimal.ZERO);

        ArticleType articleType;
        try {
            articleType = ArticleType.valueOf(article.type);
        } catch (Exception ex) {
            throw new BusinessException(
                    Messages.msg("m.stk-article-type-unknown", article.type));
        }

        // Stage 1 : recalcule quantity + cmup, met à jour snapshots
        // article/site et metadata. Référence aux champs courants via
        // "$quantity" / "$cmup" (résolus par Mongo après lookup).
        Document setComputed = new Document()
                .append("articleId", article.id)
                .append("siteId", site.id)
                .append("articleCode", article.code)
                .append("articleName", article.name)
                .append("articleUnit", article.unit)
                .append("articleType", articleType.name())
                .append("quantity", new Document("$add", List.of(
                        new Document("$ifNull", List.of("$quantity", zero)),
                        qtyInD
                )))
                // Mode « par lot » (livraison délégué, v21) : le coût de
                // l'entrée fait autorité, le CMUP prend ce PU sans pondérer.
                // Sinon, pondération standard (article, site).
                .append("cmup", replaceCmupWithUnitPrice
                        ? puInD
                        : cmupExpression(qtyInD, puInD, zero))
                .append("lastMovementAt", now)
                .append("updatedAt", now)
                .append("version", new Document("$add", List.of(
                        new Document("$ifNull", List.of("$version", 0L)),
                        1L
                )));

        // Stage 2 : valeurs par défaut à la création (upsert)
        Document setDefaults = new Document()
                .append("_id", new Document("$ifNull", List.of("$_id", newDocId)))
                .append("createdAt", new Document("$ifNull", List.of("$createdAt", now)))
                .append("alertThreshold", new Document("$ifNull", java.util.Arrays.asList(
                        "$alertThreshold",
                        // Arrays.asList accepte les null — contrairement à List.of qui
                        // jette NPE. Un article sans seuil saisi (typiquement auto-créé
                        // à l'import BC) doit pouvoir entrer en stock sans planter.
                        article.alertThreshold != null
                                ? new Decimal128(article.alertThreshold)
                                : null
                )));

        List<Bson> pipeline = List.of(
                new Document("$set", setComputed),
                new Document("$set", setDefaults)
        );

        StockItemEntity result = stockItems.collection().findOneAndUpdate(
                Filters.and(
                        Filters.eq("articleId", article.id),
                        Filters.eq("siteId", site.id)
                ),
                pipeline,
                new FindOneAndUpdateOptions()
                        .upsert(true)
                        .returnDocument(ReturnDocument.AFTER)
        );

        if (result == null) {
            throw new BusinessException(Messages.msg("m.stk-movement-apply-failed"));
        }
        return result;
    }

    /**
     * Construit l'expression Mongo qui calcule le nouveau CMUP :
     * <pre>
     *   newCmup = (oldQty * oldCmup + qtyIn * puIn) / (oldQty + qtyIn)
     *           = 0 si (oldQty + qtyIn) &lt;= 0
     * </pre>
     * Utilise {@code $let} pour réutiliser les valeurs et garder
     * l'expression lisible.
     */
    private static Document cmupExpression(Decimal128 qtyInD, Decimal128 puInD, Decimal128 zero) {
        Document innerVars = new Document()
                .append("newQty", new Document("$add", List.of("$$oldQty", "$$inQty")));

        // Le $divide peut produire un décimal non terminant (ex. 264200/7).
        // On le borne à CMUP_SCALE décimales via $round, sinon le résultat
        // hérite de toute la précision de Decimal128 (34 chiffres) et déborde
        // dès qu'on le multiplie en aval (total) → erreur d'encodage BSON.
        Document innerIn = new Document("$round", List.of(
                new Document("$cond", new Document()
                        .append("if", new Document("$lte", List.of("$$newQty", zero)))
                        .append("then", zero)
                        .append("else", new Document("$divide", List.of(
                                new Document("$add", List.of(
                                        new Document("$multiply", List.of("$$oldQty", "$$oldCmup")),
                                        new Document("$multiply", List.of("$$inQty", "$$inPu"))
                                )),
                                "$$newQty"
                        )))
                ),
                CMUP_SCALE
        ));

        Document outerVars = new Document()
                .append("oldQty", new Document("$ifNull", List.of("$quantity", zero)))
                .append("oldCmup", new Document("$ifNull", List.of("$cmup", zero)))
                .append("inQty", qtyInD)
                .append("inPu", puInD);

        return new Document("$let", new Document()
                .append("vars", outerVars)
                .append("in", new Document("$let", new Document()
                        .append("vars", innerVars)
                        .append("in", innerIn)
                ))
        );
    }

    // ─── Sortie / ajustement : qté modifiée, CMUP inchangé ──────────

    private StockItemEntity applyOutOrAdjustmentAtomic(ArticleEntity article, SiteEntity site,
                                                        BigDecimal signedQty,
                                                        boolean requireAvailability) {
        Instant now = Instant.now();
        UUID newDocId = UuidCreator.getTimeOrderedEpoch();
        Decimal128 deltaD = new Decimal128(signedQty);
        Decimal128 zero = new Decimal128(BigDecimal.ZERO);

        ArticleType articleType;
        try {
            articleType = ArticleType.valueOf(article.type);
        } catch (Exception ex) {
            throw new BusinessException(
                    Messages.msg("m.stk-article-type-unknown", article.type));
        }

        Document setComputed = new Document()
                .append("articleId", article.id)
                .append("siteId", site.id)
                .append("articleCode", article.code)
                .append("articleName", article.name)
                .append("articleUnit", article.unit)
                .append("articleType", articleType.name())
                .append("quantity", new Document("$add", List.of(
                        new Document("$ifNull", List.of("$quantity", zero)),
                        deltaD
                )))
                // CMUP inchangé : on garde la valeur courante (0 si absent)
                .append("cmup", new Document("$ifNull", List.of("$cmup", zero)))
                .append("lastMovementAt", now)
                .append("updatedAt", now)
                .append("version", new Document("$add", List.of(
                        new Document("$ifNull", List.of("$version", 0L)),
                        1L
                )));

        Document setDefaults = new Document()
                .append("_id", new Document("$ifNull", List.of("$_id", newDocId)))
                .append("createdAt", new Document("$ifNull", List.of("$createdAt", now)))
                .append("alertThreshold", new Document("$ifNull", java.util.Arrays.asList(
                        "$alertThreshold",
                        // Arrays.asList accepte les null — contrairement à List.of qui
                        // jette NPE. Un article sans seuil saisi (typiquement auto-créé
                        // à l'import BC) doit pouvoir entrer en stock sans planter.
                        article.alertThreshold != null
                                ? new Decimal128(article.alertThreshold)
                                : null
                )));

        List<Bson> pipeline = List.of(
                new Document("$set", setComputed),
                new Document("$set", setDefaults)
        );

        // Garde de disponibilité DANS le filtre : le contrôle amont est un
        // read-then-act (TOCTOU) — deux sorties concurrentes pouvaient le
        // passer toutes les deux et rendre le stock négatif. Ici, seul le
        // premier update qui satisfait quantity >= besoin gagne. Pas
        // d'upsert dans ce mode : un stock inexistant = insuffisant.
        Bson filter = requireAvailability
                ? Filters.and(
                        Filters.eq("articleId", article.id),
                        Filters.eq("siteId", site.id),
                        Filters.gte("quantity", new Decimal128(signedQty.abs())))
                : Filters.and(
                        Filters.eq("articleId", article.id),
                        Filters.eq("siteId", site.id));

        StockItemEntity result = stockItems.collection().findOneAndUpdate(
                filter,
                pipeline,
                new FindOneAndUpdateOptions()
                        .upsert(!requireAvailability)
                        .returnDocument(ReturnDocument.AFTER)
        );

        if (result == null) {
            if (requireAvailability) {
                BigDecimal current = stockItems.findByArticleAndSite(article.id, site.id)
                        .map(it -> it.quantity)
                        .orElse(BigDecimal.ZERO);
                throw new BusinessException(ErrorCode.STOCK_INSUFFICIENT,
                        Messages.msg("m.stk-insufficient",
                                current.toString(), article.unit, signedQty.abs().toString()));
            }
            throw new BusinessException(Messages.msg("m.stk-movement-apply-failed"));
        }
        return result;
    }

    // ─── Transfert inter-sites ─────────────────────────────────────

    /**
     * Transfère une quantité d'un article entre deux sites du tenant.
     * Génère une paire {@link MovementKind#TRANSFER_OUT} /
     * {@link MovementKind#TRANSFER_IN} liée par un {@code transferId} —
     * le {@code PU} de l'IN au site destination est le CMUP courant du
     * site source (le transfert ne crée pas de richesse comptable).
     */
    public TransferResult transfer(UUID articleId, UUID fromSiteId, UUID toSiteId,
                                    BigDecimal quantity, String reason, String notes,
                                    Instant occurredAt) {
        if (fromSiteId == null || toSiteId == null) {
            throw new BusinessException(Messages.msg("m.stk-transfer-sites-required"));
        }
        if (fromSiteId.equals(toSiteId)) {
            throw new BusinessException(Messages.msg("m.stk-transfer-sites-must-differ"));
        }
        if (quantity == null || quantity.signum() <= 0) {
            throw new BusinessException(Messages.msg("m.stk-positive-quantity-required"));
        }

        BigDecimal sourceCmup = stockItems.findByArticleAndSite(articleId, fromSiteId)
                .map(e -> e.cmup)
                .orElseThrow(() -> new BusinessException(
                        Messages.msg("m.stk-no-stock-on-source-site")));

        UUID transferId = UuidCreator.getTimeOrderedEpoch();
        Instant when = occurredAt != null ? occurredAt : Instant.now();
        // Transfert rétroactif : la valeur qui voyage est le CMUP du site
        // source À LA DATE D'EFFET, pas celui d'aujourd'hui — sinon le
        // coût transporté dépendrait du moment de la saisie.
        if (occurredAt != null && movements.existsLaterThan(articleId, fromSiteId, occurredAt)) {
            sourceCmup = snapshotAt(articleId, fromSiteId, occurredAt).cmup();
        }

        // 1) Sortie du site source — au CMUP source (snapshot porté par mvt.unitPrice)
        StockItemResponseDto outItem = applyMovement(new MovementInput(
                articleId, fromSiteId,
                MovementKind.TRANSFER_OUT,
                quantity, sourceCmup,
                MovementSource.TRANSFER, null, null,
                transferId, reason, notes, when
        ));

        // 2) Entrée au site destination — PU = CMUP source
        StockItemResponseDto inItem;
        try {
            inItem = applyMovement(new MovementInput(
                    articleId, toSiteId,
                    MovementKind.TRANSFER_IN,
                    quantity, sourceCmup,
                    MovementSource.TRANSFER, null, null,
                    transferId, reason, notes, when
            ));
        } catch (RuntimeException ex) {
            // Compensation : remettre au source (best-effort, sans
            // déclencher d'autre erreur). En pratique, applyMovement IN
            // ne devrait échouer que sur validation article/site, pas
            // sur état de stock — donc rare.
            try {
                applyMovement(new MovementInput(
                        articleId, fromSiteId,
                        MovementKind.IN,
                        quantity, sourceCmup,
                        MovementSource.MANUAL, "Rollback transfert " + transferId, null,
                        null, "Compensation transfert échoué", null, Instant.now()
                ));
            } catch (RuntimeException ignored) { /* swallow */ }
            throw ex;
        }

        // Traçabilité comptable du transfert — seulement si le tenant l'a
        // activée (préférence postStockTransferEntries, backlog STK-01).
        if (preferencesLookup.current().postStockTransferEntries()) {
            String fromName = sites.findById(fromSiteId).map(s -> s.name).orElse("site source");
            String toName = sites.findById(toSiteId).map(s -> s.name).orElse("site destination");
            accounting.postFromStockTransfer(
                    transferId,
                    outItem.articleType(),
                    outItem.articleName(),
                    quantity.multiply(sourceCmup),
                    fromName,
                    toName,
                    java.time.LocalDate.ofInstant(when, java.time.ZoneOffset.UTC)
            );
        }

        return new TransferResult(transferId, outItem, inItem);
    }

    /** Tuple retour d'un transfert. */
    public record TransferResult(UUID transferId,
                                  StockItemResponseDto sourceAfter,
                                  StockItemResponseDto destinationAfter) {}

    // ─── Requalification de nature ─────────────────────────────────

    public record ReclassifyResult(UUID reclassificationId,
                                    StockItemResponseDto sourceAfter,
                                    StockItemResponseDto destinationAfter,
                                    String pieceRef) {}

    /**
     * Fait passer une quantité d'une nature à une autre sur le même site :
     * une marchandise achetée pour être revendue en l'état devient matière
     * première parce qu'une part part en fabrication, ou l'inverse.
     *
     * <p>Rien ne bouge physiquement, mais tout change comptablement : la
     * charge quitte le compte d'achat de marchandises pour celui des
     * matières premières. C'est pour ça que l'écriture est produite
     * systématiquement, à la différence d'un transfert entre sites qui,
     * lui, est neutre et reste optionnel.</p>
     *
     * <p>Le coût suit la matière : l'entrée se fait au CMUP de l'article
     * source, sans quoi la requalification créerait ou détruirait de la
     * valeur au passage.</p>
     */
    public ReclassifyResult reclassify(UUID fromArticleId, UUID toArticleId, UUID siteId,
                                        BigDecimal quantity, String reason, String notes,
                                        Instant occurredAt) {
        if (fromArticleId == null || toArticleId == null || siteId == null) {
            throw new BusinessException(Messages.msg("m.stk-reclassify-articles-site-required"));
        }
        if (fromArticleId.equals(toArticleId)) {
            throw new BusinessException(Messages.msg("m.stk-reclassify-articles-must-differ"));
        }
        if (quantity == null || quantity.signum() <= 0) {
            throw new BusinessException(Messages.msg("m.stk-positive-quantity-required"));
        }
        ArticleEntity from = articles.findById(fromArticleId).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.stk-article-not-found", fromArticleId)));
        ArticleEntity to = articles.findById(toArticleId).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.stk-article-not-found", toArticleId)));

        ArticleType fromType = parseType(from.type);
        ArticleType toType = parseType(to.type);
        if (fromType == toType) {
            throw new BusinessException(Messages.msg("m.stk-reclassify-same-nature"));
        }
        if (!isReclassifiable(fromType) || !isReclassifiable(toType)) {
            throw new BusinessException(Messages.msg("m.stk-reclassify-only-goods-raw"));
        }
        if (!Objects.equals(from.unit, to.unit)) {
            throw new BusinessException(
                    Messages.msg("m.stk-reclassify-units-differ", from.unit, to.unit));
        }

        BigDecimal cmup = stockItems.findByArticleAndSite(fromArticleId, siteId)
                .map(e -> e.cmup)
                .orElseThrow(() -> new BusinessException(
                        Messages.msg("m.stk-no-stock-of-article-on-site", from.name)));

        UUID reclassificationId = UuidCreator.getTimeOrderedEpoch();
        Instant when = occurredAt != null ? occurredAt : Instant.now();
        // Comme le transfert : en rétroactif, le coût qui suit la matière
        // est le CMUP de l'article source à la date d'effet.
        if (occurredAt != null && movements.existsLaterThan(fromArticleId, siteId, occurredAt)) {
            cmup = snapshotAt(fromArticleId, siteId, occurredAt).cmup();
        }
        String motive = reason != null && !reason.isBlank()
                ? reason : "Requalification " + from.name + " vers " + to.name;

        StockItemResponseDto sourceAfter = applyMovement(new MovementInput(
                fromArticleId, siteId, MovementKind.TRANSFER_OUT,
                quantity, cmup,
                MovementSource.RECLASSIFICATION, null, null,
                reclassificationId, motive, notes, when));

        StockItemResponseDto destinationAfter;
        try {
            destinationAfter = applyMovement(new MovementInput(
                    toArticleId, siteId, MovementKind.TRANSFER_IN,
                    quantity, cmup,
                    MovementSource.RECLASSIFICATION, null, null,
                    reclassificationId, motive, notes, when));
        } catch (RuntimeException ex) {
            try {
                applyMovement(new MovementInput(
                        fromArticleId, siteId, MovementKind.IN,
                        quantity, cmup,
                        MovementSource.MANUAL, "Rollback requalification " + reclassificationId, null,
                        null, "Compensation requalification échouée", null, Instant.now()));
            } catch (RuntimeException ignored) { /* best-effort */ }
            throw ex;
        }

        BigDecimal value = quantity.multiply(cmup);
        String pieceRef = accounting.postFromStockReclassification(
                        reclassificationId, fromType, toType, from.name, to.name, value,
                        when.atZone(java.time.ZoneOffset.UTC).toLocalDate())
                .map(p -> p.ref).orElse(null);

        audit.event(AuditEventType.STOCK_TRANSFER_RECORDED)
                .actorEmail(actor())
                .target("stock_reclassification", reclassificationId.toString(), motive)
                .tenant(tenantContext.tenantId(), null)
                .description("Requalification " + quantity + " " + from.unit + " : « " + from.name
                        + " » vers « " + to.name + " »")
                .record();

        return new ReclassifyResult(reclassificationId, sourceAfter, destinationAfter, pieceRef);
    }

    /** Seules ces deux natures se requalifient : les autres n'ont pas de sens ici. */
    private static boolean isReclassifiable(ArticleType type) {
        return type == ArticleType.MERCHANDISE || type == ArticleType.RAW_MATERIAL;
    }

    private static ArticleType parseType(String name) {
        if (name == null) return ArticleType.RAW_MATERIAL;
        try { return ArticleType.valueOf(name); }
        catch (IllegalArgumentException e) { return ArticleType.RAW_MATERIAL; }
    }

    // ─── Amorçage initial ──────────────────────────────────────────

    /**
     * Amorce le stock initial d'un site pour N articles. Refuse les
     * lignes dont le couple (article, site) a déjà un mouvement —
     * l'amorçage est unique par couple. Les autres lignes sont posées.
     */
    public OpeningResult recordOpeningBatch(UUID siteId, List<OpeningLine> lines,
                                              Instant occurredAt) {
        if (siteId == null) throw new BusinessException(Messages.msg("m.stk-site-required"));
        if (lines == null || lines.isEmpty()) {
            throw new BusinessException(Messages.msg("m.stk-opening-line-required"));
        }
        List<StockItemResponseDto> created = new ArrayList<>();
        List<OpeningRejection> rejected = new ArrayList<>();
        for (OpeningLine line : lines) {
            try {
                StockItemResponseDto r = applyMovement(new MovementInput(
                        line.articleId(), siteId,
                        MovementKind.OPENING,
                        line.quantity(), line.unitPrice(),
                        MovementSource.OPENING, null, null,
                        null, "Amorçage initial", line.notes(),
                        occurredAt != null ? occurredAt : Instant.now(),
                        false, null, false, line.bags()
                ));
                created.add(r);
            } catch (BusinessException ex) {
                rejected.add(new OpeningRejection(line.articleId(), ex.getMessage()));
            }
        }
        return new OpeningResult(created, rejected);
    }

    /**
     * Le vrac encore chargeable d'un site : ce que le magasin détient
     * sans qu'aucun reçu ne le nomme, stock de départ et matière reçue
     * d'un autre site.
     */
    public List<com.ntech.cabosse.stock.dto.DispatchableOpeningDto> dispatchableOpenings(
            UUID siteId, UUID articleId) {
        List<com.ntech.cabosse.stock.entity.StockMovementEntity> sources =
                movements.listDispatchableBulk(siteId, articleId);
        List<com.ntech.cabosse.stock.dto.DispatchableOpeningDto> out =
                new java.util.ArrayList<>(sources.size());
        // Le brassage se déduit du vrac, pas des reçus : c'est la
        // matière en vrac qui perd du poids, et les reçus gardent celui
        // de leur livraison (expert, 15/10/2026). Il se consomme une
        // seule fois, du plus ancien au plus récent : le retrancher de
        // chaque source le compterait autant de fois qu'il y en a.
        java.util.Map<String, BigDecimal> weightLeft = new java.util.HashMap<>();
        java.util.Map<String, Integer> bagsLeft = new java.util.HashMap<>();
        for (com.ntech.cabosse.stock.entity.StockMovementEntity m : sources) {
            String key = m.siteId + "|" + m.articleId;
            if (!weightLeft.containsKey(key)) {
                var shrinkage = corrections.totalShrinkage(m.siteId, m.articleId);
                weightLeft.put(key, shrinkage.weightKg());
                bagsLeft.put(key, shrinkage.bags());
            }
            BigDecimal posed = nz(m.quantitySigned).abs();
            BigDecimal stillHere = posed.subtract(nz(m.dispatchedKg)).max(BigDecimal.ZERO);
            BigDecimal absorbed = weightLeft.get(key).min(stillHere);
            weightLeft.put(key, weightLeft.get(key).subtract(absorbed));
            BigDecimal available = stillHere.subtract(absorbed);

            Integer bags = m.bags;
            if (bags != null) {
                int takeBags = Math.min(bagsLeft.get(key), bags);
                bagsLeft.put(key, bagsLeft.get(key) - takeBags);
                bags = bags - takeBags;
            }
            out.add(new com.ntech.cabosse.stock.dto.DispatchableOpeningDto(
                    m.id, m.ref,
                    m.occurredAt == null ? null
                            : m.occurredAt.atZone(java.time.ZoneOffset.UTC).toLocalDate(),
                    m.articleId, m.articleCode, m.articleName, m.articleUnit, m.siteId,
                    posed, available, bags, m.unitPrice,
                    m.kind == com.ntech.cabosse.stock.entity.MovementKind.TRANSFER_IN
                            ? "TRANSFER" : "OPENING",
                    posed.subtract(absorbed)));
        }
        return out;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Les articles déjà mouvementés sur un site : ils ne s'amorcent plus. */
    public List<UUID> articlesAlreadyMoved(UUID siteId) {
        if (siteId == null) return List.of();
        return movements.articleIdsWithMovement(siteId);
    }

    public record OpeningLine(UUID articleId, BigDecimal quantity,
                                BigDecimal unitPrice, String notes,
                                /** Sacs en magasin au départ. Le stock ne les suit pas ailleurs. */
                                Integer bags) {}
    public record OpeningRejection(UUID articleId, String reason) {}
    public record OpeningResult(List<StockItemResponseDto> created,
                                  List<OpeningRejection> rejected) {}

    // ─── Inventaire physique ───────────────────────────────────────

    /**
     * Saisie d'un inventaire physique sur un site : pour chaque ligne,
     * compare la quantité comptée à la quantité théorique courante et
     * pose un {@link MovementKind#ADJUSTMENT} si l'écart est non nul.
     *
     * <p>Le motif global est repris sur chaque ajustement. Une ligne
     * sans écart ne génère aucun mouvement (silencieuse).</p>
     */
    public InventoryResult recordInventoryBatch(UUID siteId, List<InventoryLine> lines,
                                                  String reason, Instant occurredAt) {
        if (siteId == null) throw new BusinessException(Messages.msg("m.stk-site-required"));
        if (lines == null || lines.isEmpty()) {
            throw new BusinessException(Messages.msg("m.stk-inventory-line-required"));
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(Messages.msg("m.stk-inventory-reason-required"));
        }
        Instant when = occurredAt != null ? occurredAt : Instant.now();

        List<InventoryAdjustment> adjustments = new ArrayList<>();
        List<OpeningRejection> rejected = new ArrayList<>();
        int noChange = 0;

        for (InventoryLine line : lines) {
            BigDecimal theoretical = stockItems.findByArticleAndSite(line.articleId(), siteId)
                    .map(e -> e.quantity)
                    .orElse(BigDecimal.ZERO);
            BigDecimal delta = line.countedQuantity().subtract(theoretical);
            if (delta.signum() == 0) {
                noChange++;
                continue;
            }
            try {
                StockItemResponseDto after = applyMovement(new MovementInput(
                        line.articleId(), siteId,
                        MovementKind.ADJUSTMENT,
                        delta, null,
                        MovementSource.INVENTORY, null, null,
                        null, reason, line.notes(), when
                ));
                adjustments.add(new InventoryAdjustment(
                        line.articleId(), theoretical, line.countedQuantity(), delta, after
                ));
            } catch (BusinessException ex) {
                rejected.add(new OpeningRejection(line.articleId(), ex.getMessage()));
            }
        }
        return new InventoryResult(adjustments, rejected, noChange);
    }

    public record InventoryLine(UUID articleId, BigDecimal countedQuantity, String notes) {}
    public record InventoryAdjustment(UUID articleId,
                                        BigDecimal theoretical,
                                        BigDecimal counted,
                                        BigDecimal delta,
                                        StockItemResponseDto after) {}
    public record InventoryResult(List<InventoryAdjustment> adjustments,
                                    List<OpeningRejection> rejected,
                                    int noChangeCount) {}

    // ─── Photo d'inventaire à date ─────────────────────────────────

    /**
     * Reconstruit la position {@code (qty, cmup)} d'un couple
     * (article, site) à une date passée, en rejouant en sens inverse
     * les mouvements postérieurs à {@code asOf} depuis la position
     * courante.
     *
     * <p>Pour le CMUP : on reprend le CMUP du dernier mouvement
     * antérieur (snapshot {@code cmupAfter} figé sur chaque mvt).
     * Si aucun mvt antérieur, CMUP = 0.</p>
     */
    public SnapshotPoint snapshotAt(UUID articleId, UUID siteId, Instant asOf) {
        StockItemEntity current = stockItems.findByArticleAndSite(articleId, siteId)
                .orElse(null);
        BigDecimal qty = current != null ? current.quantity : BigDecimal.ZERO;
        // On part de la qté courante, on retire les delta des mvts postérieurs.
        List<StockMovementEntity> after = movements.listAfter(articleId, siteId, asOf);
        for (StockMovementEntity m : after) {
            // m.quantitySigned est ce qui a été AJOUTÉ par ce mvt — on retire
            // pour revenir en arrière.
            qty = qty.subtract(m.quantitySigned != null ? m.quantitySigned : BigDecimal.ZERO);
        }
        // Trouver le dernier mvt à <= asOf pour récupérer le CMUP figé
        BigDecimal cmup = BigDecimal.ZERO;
        if (current != null) {
            List<StockMovementEntity> page = movements.listByArticleAndSite(articleId, siteId, 1000, 0);
            // page est trié par occurredAt:-1
            for (StockMovementEntity m : page) {
                if (m.occurredAt != null && !m.occurredAt.isAfter(asOf)) {
                    cmup = m.cmupAfter != null ? m.cmupAfter : BigDecimal.ZERO;
                    break;
                }
            }
        }
        return new SnapshotPoint(articleId, siteId, asOf, qty, cmup);
    }

    /**
     * Photo d'inventaire d'un site à une date — retourne la même forme
     * que {@link #listBySite}, donc directement consommable par le
     * frontend, mais avec {@code quantity} et {@code cmup} recalés
     * à {@code asOf}.
     */
    public List<StockItemResponseDto> snapshotBySiteAsItems(UUID siteId, Instant asOf) {
        List<StockItemEntity> current = stockItems.listBySite(siteId, null, null, false);
        List<StockItemResponseDto> out = new ArrayList<>(current.size());
        String siteName = siteNameOf(siteId);
        for (StockItemEntity it : current) {
            SnapshotPoint p = snapshotAt(it.articleId, siteId, asOf);
            // Construit un DTO avec les snapshots article du present + qté/CMUP du passé
            StockItemEntity snap = cloneAsOf(it, p.quantity(), p.cmup());
            out.add(StockItemResponseDto.from(snap, 20, siteName));
        }
        return out;
    }

    private static StockItemEntity cloneAsOf(StockItemEntity src, BigDecimal qty, BigDecimal cmup) {
        StockItemEntity e = new StockItemEntity();
        e.id = src.id;
        e.articleId = src.articleId;
        e.siteId = src.siteId;
        e.articleCode = src.articleCode;
        e.articleName = src.articleName;
        e.articleUnit = src.articleUnit;
        e.articleType = src.articleType;
        e.quantity = qty != null ? qty : BigDecimal.ZERO;
        e.cmup = cmup != null ? cmup : BigDecimal.ZERO;
        e.alertThreshold = src.alertThreshold;
        e.lastMovementAt = src.lastMovementAt;
        e.createdAt = src.createdAt;
        e.updatedAt = src.updatedAt;
        return e;
    }

    /**
     * Photo d'inventaire pour tous les articles d'un site à
     * {@code asOf}. Forme tuple (article, qté, CMUP). Pour la même
     * information sous forme de {@link StockItemResponseDto} (plus
     * pratique côté frontend), préférer {@link #snapshotBySiteAsItems}.
     */
    public List<SnapshotPoint> snapshotBySite(UUID siteId, Instant asOf) {
        Map<UUID, SnapshotPoint> byArticle = new LinkedHashMap<>();
        // Initialise avec l'état courant
        for (StockItemEntity it : stockItems.listBySite(siteId, null, null, false)) {
            byArticle.put(it.articleId, new SnapshotPoint(
                    it.articleId, siteId, asOf, it.quantity, it.cmup
            ));
        }
        // Rejoue en sens inverse les mvts postérieurs
        List<StockMovementEntity> after = movements.listAfterForSite(siteId, asOf);
        for (StockMovementEntity m : after) {
            SnapshotPoint p = byArticle.get(m.articleId);
            BigDecimal q = (p != null ? p.quantity() : BigDecimal.ZERO)
                    .subtract(m.quantitySigned != null ? m.quantitySigned : BigDecimal.ZERO);
            // CMUP : on garde celui du dernier mvt à <= asOf, sinon 0
            BigDecimal cmup = (p != null) ? p.cmup() : BigDecimal.ZERO;
            byArticle.put(m.articleId, new SnapshotPoint(m.articleId, siteId, asOf, q, cmup));
        }
        // Récupère le CMUP au point dans le temps pour chaque article
        // (loop léger — N appels en BD ; acceptable pour un export, à
        // optimiser plus tard avec un index/aggregation si volume grossit).
        List<SnapshotPoint> result = new ArrayList<>(byArticle.size());
        for (SnapshotPoint p : byArticle.values()) {
            SnapshotPoint refined = snapshotAt(p.articleId(), siteId, asOf);
            // refined recalcule qty proprement + récupère le CMUP au bon moment
            result.add(refined);
        }
        result.sort(Comparator.comparing(SnapshotPoint::articleId));
        return result;
    }

    public record SnapshotPoint(UUID articleId, UUID siteId, Instant asOf,
                                  BigDecimal quantity, BigDecimal cmup) {}

    // ─── Helpers ────────────────────────────────────────────────────

    /**
     * Borne un {@link BigDecimal} à un nombre fixe de décimales avant
     * persistance. Indispensable : un CMUP issu d'une division non
     * terminante (ex. 264200/7) traîne sinon la pleine précision de
     * Decimal128 (34 chiffres) et son produit ({@code total}) déborde
     * la capacité d'encodage BSON. Préserve {@code null}.
     */
    private static BigDecimal bounded(BigDecimal v, int scale) {
        return v == null ? null : v.setScale(scale, RoundingMode.HALF_UP);
    }

    private static boolean isEntryKind(MovementKind k) {
        return k == MovementKind.IN
                || k == MovementKind.OPENING
                || k == MovementKind.TRANSFER_IN;
    }

    private ArticleEntity loadArticle(UUID id) {
        ArticleEntity a = articles.findById(id).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.stk-article-not-found", id))
        );
        if (!a.active) throw new BusinessException(Messages.msg("m.stk-article-inactive", a.name));
        if (!a.stockable) throw new BusinessException(
                Messages.msg("m.stk-article-not-stockable", a.name));
        return a;
    }

    private SiteEntity loadSite(UUID id) {
        SiteEntity s = sites.findById(id).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.stk-site-not-found", id))
        );
        if (!s.active) throw new BusinessException(Messages.msg("m.stk-site-inactive", s.name));
        return s;
    }
}
