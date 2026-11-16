package com.ntech.cabosse.me.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Payload PATCH des préférences opérationnelles du tenant courant —
 * {@code PUT /api/v1/me/tenant/preferences}.
 *
 * <p>Tous les champs sont nullables : un champ absent signifie « ne pas
 * modifier ». Cela permet au front d'éditer un seul flag (par exemple
 * {@code vatRecoverable}) sans avoir à renvoyer la totalité du payload
 * préférences.</p>
 *
 * <p>Au MVP, seul {@code vatRecoverable} est éditable par cet endpoint.
 * Les autres champs (currency, language, timezone) restent gérés depuis
 * le back-office plateforme via {@code TenantUpdateService} — leur
 * exposition ici se fera quand la fiche tenant côté admin tenant les
 * couvrira.</p>
 */
@Schema(description = "PATCH des préférences tenant : null = ne pas modifier")
public record UpdateTenantPreferencesPayloadDto(

        @Schema(description = "Si vrai (défaut métier), l'entreprise récupère la TVA sur ses achats. "
                + "Si faux, la TVA des achats devient une charge incorporée au CMUP.",
                example = "false")
        Boolean vatRecoverable,

        @Schema(description = "Génère la pièce « part sociale » à la validation d'une adhésion.")
        Boolean postMemberCapitalEntries,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-capital-2-a-8-chiffres}")
        @Schema(description = "Compte SYSCOHADA crédité pour les parts sociales.", example = "101000")
        String memberCapitalAccount,

        @Schema(description = "Génère une écriture de traçabilité sur les transferts inter-sites.")
        Boolean postStockTransferEntries,

        @jakarta.validation.constraints.DecimalMin(value = "0",
                message = "{v.seuil-en-pourcentage-negatif-interdit}")
        @jakarta.validation.constraints.DecimalMax(value = "100",
                message = "{v.seuil-en-pourcentage-superieur-a-100-interdit}")
        @Schema(description = "Seuil d'écart d'inventaire significatif, en % du théorique.")
        @jakarta.validation.constraints.DecimalMin(value = "0", message = "{v.pourcentage-negatif-interdit}") @jakarta.validation.constraints.DecimalMax(value = "100", message = "{v.pourcentage-superieur-a-100}") java.math.BigDecimal inventoryAlertThresholdPct,

        @jakarta.validation.constraints.DecimalMin(value = "0",
                message = "{v.seuil-en-amount-negatif-interdit}")
        @Schema(description = "Seuil d'écart d'inventaire significatif, en valeur absolue FCFA.")
        java.math.BigDecimal inventoryAlertThresholdAmount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(TENANT_ADMIN|PLATFORM_ONLY)$",
                message = "{v.politique-de-reouverture-tenant-admin-ou-platform-only}")
        @Schema(description = "Qui peut rouvrir une période comptable clôturée.",
                enumeration = { "TENANT_ADMIN", "PLATFORM_ONLY" })
        String periodReopenPolicy,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-tva-deductible-2-a-8-chiffres}")
        @Schema(description = "Compte SYSCOHADA débité pour la TVA déductible sur achats.",
                example = "445660")
        String vatDeductibleAccount,
        String vatCollectedAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(DIRECT|SUBSCRIPTION)$",
                message = "{v.cycle-des-parts-sociales-direct-ou-subscription}")
        @Schema(description = "Cycle comptable des parts sociales.",
                enumeration = { "DIRECT", "SUBSCRIPTION" })
        String memberCapitalFlow,

        @Schema(description = "Inclut les transferts inter-magasins dans les états analytiques.")
        Boolean analyticsIncludeStockTransfers,

        @jakarta.validation.constraints.Min(value = 1, message = "{v.mois-de-debut-1-a-12}")
        @jakarta.validation.constraints.Max(value = 12, message = "{v.mois-de-debut-1-a-12}")
        @Schema(description = "Mois de début de l'exercice comptable (1 à 12).")
        Integer fiscalYearStartMonth,

        @jakarta.validation.constraints.DecimalMin(value = "0", message = "{v.taux-d-impot-negatif-interdit}")
        @jakarta.validation.constraints.DecimalMax(value = "100", message = "{v.taux-d-impot-superieur-a-100-interdit}")
        @Schema(description = "Taux d'impôt sur le résultat (%).")
        java.math.BigDecimal incomeTaxRatePct,

        @Schema(description = "Impose un centre de coût sur chaque ligne de charge à la validation d'OD.")
        Boolean costCenterRequired,

        @Schema(description = "Active le circuit de contrôle interne des achats (DA avant BC).")
        Boolean purchaseRequestEnabled,

        @jakarta.validation.constraints.DecimalMin(value = "0", message = "{v.seuil-negatif-interdit}")
        @Schema(description = "Seuil FCFA au-dessus duquel une demande d'achat approuvée est exigée.")
        java.math.BigDecimal purchaseRequestThreshold,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-d-avance-2-a-8-chiffres}")
        @Schema(description = "Compte SYSCOHADA des avances aux délégués collecteurs.")
        String collectorAdvanceAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(BY_LOT|WEIGHTED_CMUP)$",
                message = "{v.valorisation-collecteur-by-lot-weighted-cmup}")
        @Schema(description = "Valorisation d'une livraison délégué : BY_LOT (coût de l'avance) ou WEIGHTED_CMUP.")
        String collectorDeliveryValuation,

        @Schema(description = "Bloque le démarrage d'un OF si une matière dépasse le stock disponible.")
        Boolean blockProductionOnStockShortage,

        @jakarta.validation.constraints.Min(value = 0, message = "{v.pourcentage-negatif-interdit}")
        @jakarta.validation.constraints.Max(value = 100, message = "{v.pourcentage-superieur-a-100-interdit}")
        @Schema(description = "Pourcentage du seuil d'alerte sous lequel le stock passe en critique.")
        Integer stockMinWarningPct,

        @jakarta.validation.constraints.Min(value = 0, message = "{v.pourcentage-negatif-interdit}")
        @jakarta.validation.constraints.Max(value = 100, message = "{v.pourcentage-superieur-a-100-interdit}")
        @Schema(description = "Objectif indicatif de taux de marge brute de campagne, en pourcent.")
        Integer grossMarginTargetPct,

        @jakarta.validation.constraints.Min(value = 0, message = "{v.pourcentage-negatif-interdit}")
        @jakarta.validation.constraints.Max(value = 100, message = "{v.pourcentage-superieur-a-100-interdit}")
        @Schema(description = "Objectif indicatif de taux de marge nette de campagne, en pourcent.")
        Integer netMarginTargetPct,

        @jakarta.validation.constraints.Min(value = 1, message = "{v.duree-de-validite-inferieure-a-1-mois-interdite}")
        @jakarta.validation.constraints.Max(value = 120, message = "{v.duree-de-validite-superieure-a-120-mois-interdite}")
        @Schema(description = "Durée de validité d'une enquête producteur, en mois.")
        Integer producerFileValidityMonths,

        @Schema(description = "Bloque l'achat au producteur si son dossier est incomplet ou périmé.")
        Boolean blockProducerPurchaseOnIncompleteFile,

        @Schema(description = "Exige une pièce d'identité scannée, et un mandat pour un paiement mobile money à un tiers.")
        Boolean requireProducerPaymentVigilance,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(NONE|PER_KG|PERCENT)$",
                message = "{v.remuneration-delegue-none-per-kg-percent}")
        @Schema(description = "Rémunération du délégué collecteur sur les reçus rattachés.")
        String delegateMarginMode,

        @jakarta.validation.constraints.DecimalMin(value = "0", message = "{v.taux-negatif-interdit}")
        @Schema(description = "Taux de rémunération par défaut du délégué (FCFA/kg ou %).")
        java.math.BigDecimal delegateMarginRate,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-de-remuneration-2-a-8-chiffres}")
        @Schema(description = "Compte de charge de la rémunération des délégués.")
        String delegateMarginAccount,

        @Schema(description = "Autorise un reçu partiellement payé au producteur.")
        Boolean producerPartialPaymentEnabled,

        @Schema(description = "La collecte se comptabilise en mandat, sans charge d'achat.")
        Boolean collectionOnBehalf,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.numero-de-compte-invalide}")
        @Schema(description = "Compte d'avances de collecte, contrepartie du reçu en mandat.")
        String collectionAdvanceAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.numero-de-compte-invalide}")
        @Schema(description = "Compte de la commission de collecte.")
        String collectionCommissionAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-de-dette-producteur-2-a-8-chiffres}")
        @Schema(description = "Compte de dette envers les producteurs (reliquats).")
        String producerPayableAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,20}$",
                message = "{v.racine-comptes-societaires-2-a-20-chiffres}")
        @Schema(description = "Racine des comptes auxiliaires des sociétaires ; vide pour ne plus rien ouvrir d'office.")
        String memberSupplierAccountRoot,
        String delegatePayableAccount,

        @jakarta.validation.constraints.Size(max = 60, message = "{v.type-de-code-trop-long}")
        @Schema(description = "Type de code externe producteur qui fait référence.")
        String producerReferenceCodeType,

        @jakarta.validation.constraints.DecimalMin(value = "0", message = "{v.seuil-negatif-interdit}")
        @Schema(description = "Seuil d'approbation de gouvernance des crédits producteurs.")
        java.math.BigDecimal memberCreditApprovalThreshold,

        @jakarta.validation.constraints.DecimalMin(value = "0", message = "{v.seuil-negatif-interdit}")
        @Schema(description = "Seuil d'approbation de gouvernance des avances aux délégués. "
                + "Réglage distinct de celui des producteurs.")
        java.math.BigDecimal collectorAdvanceApprovalThreshold,
        /**
         * Qui passe par une approbation avant d'être réglé de son solde :
         * NONE, ALL, DELEGATES ou MEMBERS (expert, 12/09/2026).
         */
        String settlementApprovalScope,
        /**
         * Comptes de charge qui composent le coût d'achat, au-delà du
         * prix payé au producteur (coopérative, 13/09/2026).
         */
        java.util.List<String> purchaseCostAccounts,
        java.math.BigDecimal settlementApprovalThreshold,
        java.math.BigDecimal settlementGovernanceThreshold,
        /**
         * Moyens de règlement qui exigent le second échelon quel que
         * soit le montant (expert-comptable, 13/09/2026).
         */
        java.util.List<String> settlementGovernanceMethods,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-de-creance-2-a-8-chiffres}")
        @Schema(description = "Compte de créance sur les producteurs.")
        String memberCreditAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^[0-9]{2,8}$",
                message = "{v.compte-d-ecart-de-tresorerie-2-a-8-chiffres}")
        @Schema(description = "Compte où se constate un écart de trésorerie.")
        String cashDiscrepancyAccount,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(CAMPAIGN|PARCEL)$",
                message = "{v.base-du-potentiel-campaign-ou-parcel}")
        @Schema(description = "Ce que désigne le potentiel d'une parcelle : CAMPAIGN ou PARCEL.")
        String productionPotentialBasis,

        @Schema(description = "Rappeler le potentiel attendu à la saisie d'une récolte.")
        Boolean showPotentialOnHarvest,

        @Schema(description = "Saisir le poids de cabosses en plus des fèves fraîches.")
        Boolean capturePodsWeight,

        @Schema(description = "Saisir le poids de fèves fraîches à la récolte.")
        Boolean captureFreshBeansWeight,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(DATE|MANUAL)$",
                message = "{v.rattachement-campagne-date-ou-manual}")
        @Schema(description = "Comment une opération rejoint une campagne : DATE ou MANUAL.")
        String campaignAssignmentMode,

        @jakarta.validation.constraints.Pattern(
                regexp = "^$|^(QUARANTINE|POST_TO_OPEN_PERIOD|REFUSE)$",
                message = "{v.periode-close-quarantaine-report-ou-refus}")
        @Schema(description = "Écriture arrivée après la clôture de sa période : QUARANTINE, "
                + "POST_TO_OPEN_PERIOD ou REFUSE.")
        String closedPeriodPolicy,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(CAMPAIGN|MANUAL)$",
                message = "{v.prix-producteur-campagne-ou-manuel}")
        @Schema(description = "Prix garanti au reçu : CAMPAIGN ou MANUAL.")
        String producerPriceSource,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(COMPUTED|MANUAL)$",
                message = "{v.montant-recu-calcule-ou-manuel}")
        @Schema(description = "Montant du reçu : COMPUTED ou MANUAL.")
        String producerAmountMode,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(WEIGHED|FROM_BAGS)$",
                message = "{v.poids-pese-ou-au-sac}")
        @Schema(description = "Poids du reçu : WEIGHED ou FROM_BAGS.")
        String producerWeightMode,

        @Schema(description = "Site imposé au reçu producteur.")
        Boolean producerPurchaseSiteRequired,

        @Schema(description = "Nombre de sacs exigé sur le reçu producteur.")
        Boolean producerBagsRequired,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(AUTO|MANUAL)$",
                message = "{v.compta-reception-auto-ou-manuel}")
        @Schema(description = "Écriture du reçu producteur : AUTO ou MANUAL.")
        String receiptAccountingMode,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(LIGHT|DARK|SYSTEM)$",
                message = "{v.theme-clair-sombre-ou-systeme}")
        @Schema(description = "Thème de la structure : LIGHT, DARK ou SYSTEM.")
        String themeMode,

        @jakarta.validation.constraints.Pattern(regexp = "^$|^(COMFORTABLE|COMPACT)$",
                message = "{v.densite-confortable-ou-compacte}")
        @Schema(description = "Espacement des tableaux et formulaires : COMFORTABLE ou COMPACT.")
        String uiDensity,

        @jakarta.validation.constraints.Pattern(
                regexp = "^$|^(NONE|ALL|SUBSCRIPTIONS|PETTY_CASH)$",
                message = "{v.perimetre-approbation-depense}")
        @Schema(description = "Dépenses passant par une décision avant paiement : NONE, ALL, "
                + "SUBSCRIPTIONS ou PETTY_CASH.")
        String expenseApprovalScope,

        @Schema(description = "Montant à partir duquel l'approbation d'une dépense est requise.")
        java.math.BigDecimal expenseApprovalThreshold,

        @Schema(description = "Montant à partir duquel un second échelon se prononce.")
        java.math.BigDecimal expenseGovernanceThreshold

) {}
