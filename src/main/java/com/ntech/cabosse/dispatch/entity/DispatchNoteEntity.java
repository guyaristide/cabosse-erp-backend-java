package com.ntech.cabosse.dispatch.entity;

import org.bson.codecs.pojo.annotations.BsonId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Bordereau de sortie (épic magasin, CE-195, modèle à main levée de
 * l'expert du 05/09/2026). Tenant-scopé (collection {@code dispatch_notes}).
 *
 * <p>Le document du chargement d'un camion vers le client : une livraison
 * = un bordereau. Il se compose en appelant des reçus d'achat (les « BR »
 * du carnet), au besoin partiellement, le reliquat d'un reçu servant au
 * chargement suivant. Chaque ligne sort du stock au CMUP avec le lot du
 * reçu ; la vente appellera le bordereau (CE-194) et n'aura plus de stock
 * à sortir.</p>
 */
public class DispatchNoteEntity {

    @BsonId
    public UUID id;

    /** Référence affichable {@code BS-YYYY-NNNN}. */
    public String ref;

    public LocalDate date;

    public UUID siteId;
    public String siteName;

    // ─── Article chargé (celui des reçus appelés) ───
    public UUID articleId;
    public String articleCode;
    public String articleName;
    public String articleUnit;

    /** Client destinataire, quand il est connu au chargement. */
    public UUID customerId;
    public String customerName;

    /** Camion, comme sur le bordereau de réception. */
    public String truckNumber;

    /**
     * Où le camion décharge : port de San Pedro, Abidjan, un magasin
     * client. Saisie libre, par choix de la coopérative (22/09/2026) :
     * les destinations sont peu nombreuses mais varient d'une campagne à
     * l'autre, et un référentiel à tenir coûterait plus qu'il ne rendrait.
     */
    public String destination;

    public UUID campaignId;
    public Integer campaignYear;

    public List<DispatchLine> lines;

    public BigDecimal totalGrossKg;
    /** Les sacs à charger, saisis pour le chargement (sacs reconditionnés). */
    public Integer totalBags;
    /** Somme des sacs d'origine sortis ; partielle quand une source n'en compte pas. */
    public BigDecimal totalOriginBags;
    public BigDecimal totalNetKg;

    public DispatchNoteStatus status = DispatchNoteStatus.OPEN;

    /** La vente qui a appelé ce bordereau, une fois vendue. */
    public UUID saleId;
    public String saleRef;

    public String notes;

    // ─── Correction (14/11/2026) ───
    /** Posé le temps d'une correction : une vente n'appelle pas un chargement qui bouge. */
    public Instant editLockedAt;
    public Instant correctedAt;
    public String correctedByEmail;

    // ─── Annulation ───
    public String cancellationReason;
    public Instant cancelledAt;
    public String cancelledByEmail;


    /**
     * Pièces justificatives : le bordereau signé, la lettre de voiture, la photo du chargement. Déposées à la saisie ou plus tard,
     * quand le papier remonte (demandé le 22/10/2026).
     */
    public java.util.List<com.ntech.cabosse.shared.storage.AttachmentRef> attachments =
            new java.util.ArrayList<>();

    public Instant createdAt;
    public Instant updatedAt;
    public String createdByEmail;
    public long version = 0L;

    public DispatchNoteEntity() {}
}
