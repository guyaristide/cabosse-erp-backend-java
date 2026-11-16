package com.ntech.cabosse.dispatch.entity;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Une ligne du bordereau de sortie (CE-195) : l'appel d'un bordereau de
 * réception, au besoin partiel. Le net seul sort du stock ; le brut se
 * déduit du net et des sacs (brut = net + sacs, la règle du carnet), le
 * lot du reçu suit la ligne pour que la traçabilité aval soit exacte.
 */
public class DispatchLine {

    /** Le reçu d'achat appelé (le « BR » du carnet). */
    public UUID receiptId;
    public String receiptRef;

    /**
     * Amorçage appelé, quand la ligne prend sur le stock de départ.
     * Exclusif de {@link #receiptId} : une ligne a une source et une
     * seule (14/10/2026).
     */
    public UUID openingMovementId;
    /** Bordereau de livraison du reçu, quand il en a un : c'est le lot. */
    public String lotRef;

    public BigDecimal grossKg;
    /**
     * Sacs saisis ligne à ligne, avant le 16/11/2026. Les bordereaux
     * suivants portent {@link #originBags} et {@link #loadBags}.
     */
    public Integer bagsCount;
    public BigDecimal netKg;

    /**
     * Sacs d'origine sortis de la source : ses sacs au prorata du poids
     * sorti, décimales comprises (Fabrice, 16/11/2026). Absent quand la
     * source ne compte pas ses sacs.
     */
    public BigDecimal originBags;

    /**
     * Part de la ligne dans les sacs à charger, ces sacs reconditionnés
     * que le magasinier saisit pour tout le chargement : poids sorti ÷
     * sac moyen. La somme des lignes tombe juste sur le compte saisi.
     */
    public BigDecimal loadBags;

    /**
     * Ce que le magasinier note sur cette ligne.
     *
     * <p>Un appel partiel se justifie : « reliquat gardé pour le prochain
     * chargement », « sacs éventrés écartés ». Sans champ, l'explication
     * se perd et personne ne saura plus pourquoi ce reçu n'est sorti
     * qu'à moitié.</p>
     */
    public String comment;

    /** CMUP photographié à la sortie, pour un coût des ventes exact. */
    public BigDecimal cmupAtDispatch;

    public DispatchLine() {}
}
