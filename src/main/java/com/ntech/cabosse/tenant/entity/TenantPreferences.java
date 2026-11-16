package com.ntech.cabosse.tenant.entity;

/**
 * Préférences opérationnelles du tenant. Sub-document de {@link TenantEntity}.
 *
 * <p>Ces valeurs sont chargées dans le JWT à la connexion pour éviter
 * une lecture du control plane à chaque requête côté frontend qui
 * formate dates / montants.</p>
 *
 * <p>Stockés en String (ISO codes) plutôt qu'en enums pour rester
 * extensibles sans migration de schéma.</p>
 */
public class TenantPreferences {

    /** ISO 4217 ({@code "XOF"}, {@code "GHS"}, {@code "EUR"}, …). */
    public String currency;

    /** ISO 639-1 ({@code "fr"}, {@code "en"}). */
    public String language;

    /** IANA Time Zone ({@code "Africa/Abidjan"}, etc.). */
    public String timezone;

    /**
     * Indique si l'entreprise récupère la TVA en amont sur ses achats.
     *
     * <p>Quand {@code true} (défaut, comportement legacy) : la TVA des BC
     * est une créance fiscale, elle ne pèse pas sur le coût d'acquisition
     * — le CMUP des matières est calculé sur le PU HT.</p>
     *
     * <p>Quand {@code false} : la TVA devient une charge et doit être
     * incorporée au coût d'acquisition — le CMUP est calculé sur le
     * PU TTC ({@code HT × (1 + vatRate/100)}).</p>
     *
     * <p>Surchargeable au cas par cas par {@code PurchaseOrderEntity
     * .vatRecoverableOverride}.</p>
     *
     * <p>Typé {@code Boolean} (wrapper) — pas {@code boolean} primitif —
     * pour que les documents tenant antérieurs à l'introduction du flag
     * désérialisent en {@code null} et non en {@code false}. Le getter
     * {@link #vatRecoverable()} applique le défaut {@code true} pour
     * cette compat legacy. Aucune migration de backfill n'est requise
     * sur la collection {@code cabosse_control.tenants}.</p>
     */
    public Boolean vatRecoverable = Boolean.TRUE;

    /** Défaut métier {@code true} si le champ est absent (tenant legacy). */
    public boolean vatRecoverable() {
        return vatRecoverable == null ? true : vatRecoverable;
    }

    // ─── Réglages comptabilité / stocks (backlog MEM-02, STK-01/04, CPT-03) ───
    // Tous typés wrapper + getter à défaut : les tenants antérieurs
    // désérialisent en null et reçoivent le comportement par défaut,
    // aucun backfill requis (même patron que vatRecoverable).

    /** Génère la pièce « part sociale » à la validation d'une adhésion. Défaut vrai. */
    public Boolean postMemberCapitalEntries;

    /** Compte SYSCOHADA crédité pour les parts sociales. Défaut « 101 ». */
    public String memberCapitalAccount;

    /**
     * Génère une écriture de traçabilité sur les transferts inter-sites.
     * Défaut faux : au sein d'une même entité, le transfert est
     * comptablement neutre — n'activer que si l'expert-comptable du
     * tenant suit ses stocks par site.
     */
    public Boolean postStockTransferEntries;

    /** Seuil d'écart d'inventaire significatif, en pourcentage du théorique. Défaut 5. */
    public java.math.BigDecimal inventoryAlertThresholdPct;

    /** Seuil d'écart d'inventaire significatif, en valeur absolue FCFA. Défaut 100 000. */
    public java.math.BigDecimal inventoryAlertThresholdAmount;

    /**
     * Qui peut rouvrir une période comptable clôturée :
     * {@code TENANT_ADMIN} (défaut) ou {@code PLATFORM_ONLY} (réservé au
     * back-office plateforme).
     */
    public String periodReopenPolicy;

    public boolean postMemberCapitalEntries() {
        return postMemberCapitalEntries == null ? true : postMemberCapitalEntries;
    }

    public String memberCapitalAccount() {
        return memberCapitalAccount == null || memberCapitalAccount.isBlank()
                ? "101000" : memberCapitalAccount;
    }

    public boolean postStockTransferEntries() {
        return postStockTransferEntries != null && postStockTransferEntries;
    }

    public java.math.BigDecimal inventoryAlertThresholdPct() {
        return inventoryAlertThresholdPct == null
                ? java.math.BigDecimal.valueOf(5) : inventoryAlertThresholdPct;
    }

    public java.math.BigDecimal inventoryAlertThresholdAmount() {
        return inventoryAlertThresholdAmount == null
                ? java.math.BigDecimal.valueOf(100_000) : inventoryAlertThresholdAmount;
    }

    /**
     * Compte SYSCOHADA débité pour la TVA déductible sur achats.
     * Défaut « 44566 » (réf. jeux d'écritures v7) ; « 4456 » reste
     * accepté pour les tenants qui préfèrent le compte agrégé.
     */
    public String vatDeductibleAccount;

    /**
     * Compte SYSCOHADA crédité pour la TVA collectée sur ventes.
     *
     * <p>Il était gravé dans le code, alors que son pendant déductible se
     * paramétrait : deux comptes du même couple, l'un ouvert, l'autre non.
     * Depuis que le plan comptable s'édite, un tenant qui renumérote sa
     * TVA voyait ses ventes continuer de créditer un compte qu'il n'a
     * plus.</p>
     */
    public String vatCollectedAccount;

    /**
     * Cycle comptable des parts sociales : {@link #CAPITAL_FLOW_DIRECT}
     * (défaut, une pièce trésorerie/capital) ou
     * {@link #CAPITAL_FLOW_SUBSCRIPTION} (réf. v7 : souscription
     * 461/capital puis libération trésorerie/461).
     */
    public String memberCapitalFlow;

    /**
     * Inclut les transferts inter-magasins dans les états analytiques
     * par centre de coût. Défaut faux (les pièces miroirs gonflent les
     * charges brutes du centre). Consommé par la comptabilité analytique
     * (backlog CPT-09) — sans effet tant qu'elle n'est pas livrée.
     */
    public Boolean analyticsIncludeStockTransfers;

    public String vatDeductibleAccount() {
        return vatDeductibleAccount == null || vatDeductibleAccount.isBlank()
                ? "445660" : vatDeductibleAccount;
    }

    public String vatCollectedAccount() {
        return vatCollectedAccount == null || vatCollectedAccount.isBlank()
                ? "445700" : vatCollectedAccount;
    }

    /**
     * Mois de début de l'exercice comptable (1 à 12). Défaut janvier ;
     * une coopérative cacao peut choisir octobre pour coller à la
     * campagne (backlog CPT-12).
     */
    public Integer fiscalYearStartMonth;

    /**
     * Taux d'impôt sur le résultat (%), utilisé pour proposer le montant
     * de l'écriture 891/441 à l'arrêté. Défaut 0 (coopératives exonérées).
     */
    public java.math.BigDecimal incomeTaxRatePct;

    public int fiscalYearStartMonth() {
        return fiscalYearStartMonth == null || fiscalYearStartMonth < 1 || fiscalYearStartMonth > 12
                ? 1 : fiscalYearStartMonth;
    }

    public java.math.BigDecimal incomeTaxRatePct() {
        return incomeTaxRatePct == null ? java.math.BigDecimal.ZERO : incomeTaxRatePct;
    }

    /**
     * Impose un centre de coût analytique sur chaque ligne de charge à la
     * validation d'une OD manuelle (backlog CPT-09). Défaut faux : la
     * comptabilité analytique reste facultative tant que la coopérative
     * n'a pas fiabilisé ses centres et ses imputations par défaut.
     */
    public Boolean costCenterRequired;

    public boolean costCenterRequired() {
        return costCenterRequired != null && costCenterRequired;
    }

    /**
     * Active le circuit de contrôle interne des achats (backlog ACH-01) :
     * un bon de commande dont le total atteint {@link #purchaseRequestThreshold}
     * doit être issu d'une demande d'achat approuvée. Défaut faux.
     */
    public Boolean purchaseRequestEnabled;

    /** Seuil (FCFA) au-dessus duquel une DA approuvée est exigée. Défaut 0. */
    public java.math.BigDecimal purchaseRequestThreshold;

    public boolean purchaseRequestEnabled() {
        return purchaseRequestEnabled != null && purchaseRequestEnabled;
    }

    public java.math.BigDecimal purchaseRequestThreshold() {
        return purchaseRequestThreshold == null
                ? java.math.BigDecimal.ZERO : purchaseRequestThreshold;
    }

    /** Compte SYSCOHADA des avances aux délégués (ACH-02). Défaut « 4091 ». */
    public String collectorAdvanceAccount;

    public String collectorAdvanceAccount() {
        return collectorAdvanceAccount == null || collectorAdvanceAccount.isBlank()
                ? "409100" : collectorAdvanceAccount;
    }

    /** Valeurs autorisées de {@link #collectorDeliveryValuation}. */
    public static final String COLLECTOR_VALUATION_BY_LOT = "BY_LOT";
    public static final String COLLECTOR_VALUATION_WEIGHTED = "WEIGHTED_CMUP";

    /**
     * Méthode de valorisation d'une livraison issue d'une avance délégué
     * (réf. jeux d'écritures v21, 1er circuit Production). {@code BY_LOT}
     * (défaut) : le coût de l'avance fait autorité, le CMUP de l'article
     * prend ce coût (« coût repris de l'avance », pas de pondération).
     * {@code WEIGHTED_CMUP} : la livraison se fond dans le CMUP pondéré
     * comme un achat classique.
     */
    public String collectorDeliveryValuation;

    public String collectorDeliveryValuation() {
        return collectorDeliveryValuation == null || collectorDeliveryValuation.isBlank()
                ? COLLECTOR_VALUATION_BY_LOT : collectorDeliveryValuation;
    }

    /** {@code true} si la livraison collecteur impose son coût au CMUP (mode par lot). */
    public boolean collectorDeliveryReplacesCmup() {
        return !COLLECTOR_VALUATION_WEIGHTED.equals(collectorDeliveryValuation());
    }

    /** Valeurs autorisées de {@link #receiptAccountingMode}. */
    public static final String RECEIPT_ACCOUNTING_AUTO = "AUTO";
    public static final String RECEIPT_ACCOUNTING_MANUAL = "MANUAL";

    /**
     * Quand l'écriture d'un reçu d'achat producteur se passe.
     *
     * <p>{@code AUTO} (défaut) : à la réception, comme partout ailleurs,
     * le système constate. {@code MANUAL} : la livraison attend le
     * comptable, qui consulte le compte du fournisseur puis clique
     * « Comptabiliser maintenant » ; c'est le fonctionnement demandé par
     * l'expert (document V2 du 04/09/2026, DEC-36). Dans les deux modes,
     * le stock et le compte courant du délégué sont constatés à la
     * réception : la matière est physiquement entrée, seule la pièce
     * comptable attend.</p>
     */
    public String receiptAccountingMode;

    public String receiptAccountingMode() {
        return RECEIPT_ACCOUNTING_MANUAL.equals(receiptAccountingMode)
                ? RECEIPT_ACCOUNTING_MANUAL : RECEIPT_ACCOUNTING_AUTO;
    }

    /** Valeurs autorisées de {@link #closedPeriodPolicy}. */
    public static final String CLOSED_PERIOD_QUARANTINE = "QUARANTINE";
    public static final String CLOSED_PERIOD_POST_TO_OPEN = "POST_TO_OPEN_PERIOD";
    public static final String CLOSED_PERIOD_REFUSE = "REFUSE";

    /**
     * Que faire d'une écriture dont la période comptable s'est fermée
     * avant qu'elle n'arrive. Le cas type vient du terrain : un achat du
     * 30 septembre saisi hors ligne, synchronisé le 5 octobre alors que
     * septembre est clôturé.
     *
     * <p>{@code QUARANTINE} (défaut) : le document métier et son mouvement
     * de stock existent, l'écriture est retenue et attend le comptable, qui
     * rouvre la période ou passe une régularisation. {@code POST_TO_OPEN_PERIOD} :
     * l'écriture part dans la première période ouverte en portant la mention
     * de sa date d'origine. {@code REFUSE} : l'écriture est refusée, à charge
     * pour l'appelant de conserver l'opération et de la relancer.</p>
     *
     * <p>Dans les trois cas, une saisie n'est <strong>jamais perdue</strong> :
     * c'est le défaut que ce réglage corrige.</p>
     */
    public String closedPeriodPolicy;

    public String closedPeriodPolicy() {
        return closedPeriodPolicy == null || closedPeriodPolicy.isBlank()
                ? CLOSED_PERIOD_QUARANTINE : closedPeriodPolicy;
    }

    /**
     * Bloque le démarrage d'un ordre de fabrication si une matière dépasse
     * le stock disponible (défaut {@code true}). Désactivé, la production
     * passe et un mouvement de stock négatif traçable est créé.
     */
    public Boolean blockProductionOnStockShortage;

    public boolean blockProductionOnStockShortage() {
        return blockProductionOnStockShortage == null || blockProductionOnStockShortage;
    }

    /**
     * Pourcentage du seuil d'alerte d'un article sous lequel le stock passe
     * en alerte critique (défaut {@code 20}). Ex. 20 : critique quand la
     * quantité tombe sous 20 % du seuil minimal de l'article.
     */
    public Integer stockMinWarningPct;

    public int stockMinWarningPct() {
        return stockMinWarningPct == null ? 20 : stockMinWarningPct;
    }

    /**
     * Objectif indicatif de taux de marge brute de campagne, en pourcent
     * (défaut {@code 20}, la valeur du modèle expert CE-196). Servi en
     * repère sur la synthèse de pilotage, jamais en blocage.
     */
    public Integer grossMarginTargetPct;

    public int grossMarginTargetPct() {
        return grossMarginTargetPct == null ? 20 : grossMarginTargetPct;
    }

    /**
     * Objectif indicatif de taux de marge nette de campagne, en pourcent
     * (défaut {@code 2}). Même usage que l'objectif de marge brute.
     */
    public Integer netMarginTargetPct;

    public int netMarginTargetPct() {
        return netMarginTargetPct == null ? 2 : netMarginTargetPct;
    }

    /** Durée de validité par défaut d'une enquête producteur, en mois. */
    public static final int DEFAULT_PRODUCER_FILE_VALIDITY_MONTHS = 12;

    /**
     * Durée de validité d'une enquête producteur, en mois (backlog MEM-09).
     * Passé ce délai depuis la date de collecte, le dossier est signalé
     * comme à mettre à jour. Défaut : {@value #DEFAULT_PRODUCER_FILE_VALIDITY_MONTHS}.
     */
    public Integer producerFileValidityMonths;

    public int producerFileValidityMonths() {
        return producerFileValidityMonths == null || producerFileValidityMonths <= 0
                ? DEFAULT_PRODUCER_FILE_VALIDITY_MONTHS
                : producerFileValidityMonths;
    }

    /**
     * Bloque l'achat au producteur si son dossier est incomplet ou périmé
     * (backlog MEM-11). Désactivé par défaut : une coopérative qui démarre
     * n'a pas encore de dossiers complets et ne doit pas voir sa collecte
     * s'arrêter.
     */
    public Boolean blockProducerPurchaseOnIncompleteFile;

    public boolean blockProducerPurchaseOnIncompleteFile() {
        return blockProducerPurchaseOnIncompleteFile != null && blockProducerPurchaseOnIncompleteFile;
    }

    /**
     * Vigilance sur les paiements aux producteurs (backlog MEM-12).
     * Désactivée par défaut. Activée, un paiement au producteur exige une
     * pièce d'identité scannée au dossier, et un versement mobile money sur
     * un compte tiers exige un mandat écrit.
     */
    public Boolean requireProducerPaymentVigilance;

    public boolean requireProducerPaymentVigilance() {
        return requireProducerPaymentVigilance != null && requireProducerPaymentVigilance;
    }

    /** Valeurs autorisées de {@link #memberCapitalFlow}. */
    public static final String CAPITAL_FLOW_DIRECT = "DIRECT";
    public static final String CAPITAL_FLOW_SUBSCRIPTION = "SUBSCRIPTION";

    public String memberCapitalFlow() {
        return CAPITAL_FLOW_SUBSCRIPTION.equals(memberCapitalFlow)
                ? CAPITAL_FLOW_SUBSCRIPTION : CAPITAL_FLOW_DIRECT;
    }

    public boolean analyticsIncludeStockTransfers() {
        return analyticsIncludeStockTransfers != null && analyticsIncludeStockTransfers;
    }

    /** Valeurs autorisées de {@link #periodReopenPolicy}. */
    public static final String REOPEN_TENANT_ADMIN = "TENANT_ADMIN";
    public static final String REOPEN_PLATFORM_ONLY = "PLATFORM_ONLY";

    public String periodReopenPolicy() {
        return REOPEN_PLATFORM_ONLY.equals(periodReopenPolicy)
                ? REOPEN_PLATFORM_ONLY : REOPEN_TENANT_ADMIN;
    }

    // ─── Achat matière première au producteur (backlog NEG-01) ───

    public static final String PRODUCER_PRICE_CAMPAIGN = "CAMPAIGN";
    public static final String PRODUCER_PRICE_MANUAL = "MANUAL";
    public static final String PRODUCER_AMOUNT_COMPUTED = "COMPUTED";
    public static final String PRODUCER_AMOUNT_MANUAL = "MANUAL";
    public static final String PRODUCER_WEIGHT_WEIGHED = "WEIGHED";
    public static final String PRODUCER_WEIGHT_FROM_BAGS = "FROM_BAGS";

    /** Source du prix garanti au reçu : {@code CAMPAIGN} (pré-rempli, défaut) ou {@code MANUAL}. */
    public String producerPriceSource;

    public String producerPriceSource() {
        return PRODUCER_PRICE_MANUAL.equals(producerPriceSource)
                ? PRODUCER_PRICE_MANUAL : PRODUCER_PRICE_CAMPAIGN;
    }

    /** Montant du reçu : {@code COMPUTED} (poids × prix, défaut) ou {@code MANUAL}. */
    public String producerAmountMode;

    public String producerAmountMode() {
        return PRODUCER_AMOUNT_MANUAL.equals(producerAmountMode)
                ? PRODUCER_AMOUNT_MANUAL : PRODUCER_AMOUNT_COMPUTED;
    }

    /** Détermination du poids : {@code WEIGHED} (pesé saisi, défaut) ou {@code FROM_BAGS} (sacs × poids standard). */
    public String producerWeightMode;

    public String producerWeightMode() {
        return PRODUCER_WEIGHT_FROM_BAGS.equals(producerWeightMode)
                ? PRODUCER_WEIGHT_FROM_BAGS : PRODUCER_WEIGHT_WEIGHED;
    }

    /** Poids standard d'un sac (kg), utilisé en mode {@code FROM_BAGS}. Nullable. */
    public java.math.BigDecimal producerStandardBagKg;

    // ─── Délégué collecteur : marge et compte courant (ACH-02 / NEG-01) ───

    public static final String DELEGATE_MARGIN_NONE = "NONE";
    public static final String DELEGATE_MARGIN_PER_KG = "PER_KG";
    public static final String DELEGATE_MARGIN_PERCENT = "PERCENT";

    /**
     * Mode de rémunération du délégué collecteur sur les reçus qui lui sont
     * rattachés : {@code NONE} (défaut, il rembourse exactement ce qu'il a
     * payé aux producteurs), {@code PER_KG} (montant par kilo livré) ou
     * {@code PERCENT} (pourcentage du montant du reçu).
     */
    public String delegateMarginMode;

    public String delegateMarginMode() {
        if (DELEGATE_MARGIN_PER_KG.equals(delegateMarginMode)) return DELEGATE_MARGIN_PER_KG;
        if (DELEGATE_MARGIN_PERCENT.equals(delegateMarginMode)) return DELEGATE_MARGIN_PERCENT;
        return DELEGATE_MARGIN_NONE;
    }

    /**
     * La structure a-t-elle choisi un mode, ou n'y a-t-elle jamais touché ?
     *
     * <p>« Aucune » et « jamais réglé » rendaient la même valeur, et un
     * taux saisi sur la fiche d'un délégué restait lettre morte sans que
     * rien ne le dise : trente-huit délégués portaient leur taux et la
     * colonne de l'état restait vide (constaté en production le
     * 08/10/2026). Un refus explicite se respecte ; une case jamais
     * ouverte ne doit pas valoir refus.</p>
     */
    public boolean delegateMarginModeChosen() {
        return delegateMarginMode != null && !delegateMarginMode.isBlank();
    }

    /** Taux de marge par défaut, surchargeable délégué par délégué. */
    public java.math.BigDecimal delegateMarginRate;

    public java.math.BigDecimal delegateMarginRate() {
        return delegateMarginRate != null ? delegateMarginRate : java.math.BigDecimal.ZERO;
    }

    /** Compte de charge de la rémunération des délégués. Défaut « 632100 ». */
    /**
     * Les comptes de charge qui composent le coût d'achat, au-delà du
     * prix payé au producteur.
     *
     * <p>Demandé par la coopérative le 13/09/2026 : son tableau de bord
     * veut un coût d'achat au kilo qui comprenne les frais, et pas
     * seulement le prix bord champ. Quels frais exactement dépend du plan
     * de chaque structure, d'où le réglage plutôt qu'une liste écrite
     * dans le code.</p>
     *
     * <p>Vide, le coût complet ne s'affiche pas : mieux vaut ne rien
     * annoncer qu'annoncer un coût complet qui serait le prix nu.</p>
     */
    public java.util.List<String> purchaseCostAccounts;

    public java.util.List<String> purchaseCostAccounts() {
        return purchaseCostAccounts == null ? java.util.List.of() : purchaseCostAccounts;
    }

    public String delegateMarginAccount;

    public String delegateMarginAccount() {
        return delegateMarginAccount == null || delegateMarginAccount.isBlank()
                ? "632100" : delegateMarginAccount;
    }

    /**
     * Autorise un reçu dont le montant payé au producteur est inférieur au
     * montant dû. Le reliquat devient une dette envers le producteur, portée
     * par {@link #producerPayableAccount()}. Défaut faux : le montant payé
     * suit le montant dû.
     */
    public Boolean producerPartialPaymentEnabled;

    public boolean producerPartialPaymentEnabled() {
        return producerPartialPaymentEnabled != null && producerPartialPaymentEnabled;
    }

    /**
     * Libellé du type de code externe qui fait référence chez ce tenant
     * (« Code CCC », « Code planteur »…). Un producteur en cumule souvent
     * plusieurs ; sans cette indication, le reçu recopierait le premier de
     * la liste, qui n'est pas forcément celui que l'administration attend.
     * {@code null} : le premier code renseigné est retenu.
     */
    public String producerReferenceCodeType;

    /**
     * Montant à partir duquel un crédit ou une avance à un producteur exige
     * l'approbation de l'organe de gouvernance, en plus de celle de la
     * direction. En dessous, la direction tranche seule : faire remonter au
     * conseil une avance de carburant paralyserait le terrain. Zéro : aucune
     * approbation de gouvernance n'est imposée.
     */
    public java.math.BigDecimal memberCreditApprovalThreshold;

    public java.math.BigDecimal memberCreditApprovalThreshold() {
        return memberCreditApprovalThreshold != null
                ? memberCreditApprovalThreshold : java.math.BigDecimal.ZERO;
    }

    /**
     * Montant à partir duquel une avance à un délégué exige l'approbation
     * de l'organe de gouvernance.
     *
     * <p>Réglage distinct de celui des producteurs : les ordres de
     * grandeur n'ont rien à voir, une avance de délégué se compte en
     * millions là où un crédit producteur se compte en centaines de
     * milliers. Zéro : la gouvernance se prononce sur tout, ce qui doit
     * rester possible.</p>
     */
    // ─── Approbation des règlements de solde ────────────────────────

    /** Personne n'est concerné : le règlement reste un geste direct. */
    public static final String SETTLEMENT_APPROVAL_NONE = "NONE";
    /** Délégués et producteurs. */
    public static final String SETTLEMENT_APPROVAL_ALL = "ALL";
    /** Les délégués seulement : c'est là que se concentrent les montants. */
    public static final String SETTLEMENT_APPROVAL_DELEGATES = "DELEGATES";
    /** Les producteurs seulement. */
    public static final String SETTLEMENT_APPROVAL_MEMBERS = "MEMBERS";

    /**
     * Qui doit passer par une approbation avant d'être réglé de son solde.
     *
     * <p>Demandé par l'expert-comptable le 12/09/2026 : la comptable veut
     * pouvoir demander l'accord du président ou du directeur avant que
     * l'argent sorte. Laissé en réglage plutôt qu'en règle, parce que la
     * réponse dépend de la gouvernance de chaque structure et non du
     * logiciel.</p>
     *
     * <p>Défaut {@link #SETTLEMENT_APPROVAL_NONE} : tant que la structure
     * n'a rien décidé, rien ne change pour elle.</p>
     */
    public String settlementApprovalScope;

    public String settlementApprovalScope() {
        return settlementApprovalScope == null || settlementApprovalScope.isBlank()
                ? SETTLEMENT_APPROVAL_NONE : settlementApprovalScope;
    }

    /**
     * Montant à partir duquel l'approbation devient obligatoire.
     *
     * <p>Absent, l'approbation vaut dès le premier franc dès lors que le
     * bénéficiaire entre dans le périmètre. Zéro a le même effet et reste
     * possible : une structure qui veut tout faire remonter l'écrit.</p>
     */
    public java.math.BigDecimal settlementApprovalThreshold;

    public java.math.BigDecimal settlementApprovalThreshold() {
        return settlementApprovalThreshold == null
                ? java.math.BigDecimal.ZERO : settlementApprovalThreshold;
    }

    /**
     * Montant au-delà duquel l'approbation ordinaire ne suffit plus.
     *
     * <p>Absent, il n'y a qu'un échelon : qui peut approuver approuve
     * tout. Renseigné, le second échelon devient nécessaire au-delà,
     * exactement comme pour les avances aux délégués.</p>
     */
    public java.math.BigDecimal settlementGovernanceThreshold;

    /**
     * Les moyens de règlement qui exigent le second échelon, quel que
     * soit le montant.
     *
     * <p>Réponse de l'expert-comptable le 13/09/2026 : le pouvoir de
     * régler n'est pas le même selon l'instrument. Un chèque engage le
     * compte en banque de la structure et remonte au président du
     * conseil ; une sortie de caisse relève de la direction. Ce n'est
     * pas une question de montant, c'est une question d'instrument, et
     * les deux règles coexistent : un gros montant remonte aussi.</p>
     *
     * <p>Les valeurs sont des noms de {@code PaymentMethod}. Vide par
     * défaut, comme le reste du circuit : une structure qui n'a rien
     * décidé garde un seul échelon.</p>
     */
    public java.util.List<String> settlementGovernanceMethods;

    public java.util.List<String> settlementGovernanceMethods() {
        return settlementGovernanceMethods == null
                ? java.util.List.of() : settlementGovernanceMethods;
    }

    public java.math.BigDecimal collectorAdvanceApprovalThreshold;

    public java.math.BigDecimal collectorAdvanceApprovalThreshold() {
        return collectorAdvanceApprovalThreshold != null
                ? collectorAdvanceApprovalThreshold : java.math.BigDecimal.ZERO;
    }

    /**
     * Compte de créance sur les producteurs au titre des crédits et avances.
     * Distinct du compte d'avance aux délégués : mélanger les deux rendrait
     * la balance illisible pour le cabinet. Défaut « 409200 ».
     */
    public String memberCreditAccount;

    public String memberCreditAccount() {
        return memberCreditAccount == null || memberCreditAccount.isBlank()
                ? "409200" : memberCreditAccount;
    }

    /**
     * Compte où se constate un écart de trésorerie : manquant à l'arrivée
     * d'un transport de fonds, ou différence entre la caisse comptée et le
     * solde attendu. Défaut « 658800 » (charges diverses). Un excédent y
     * est porté au crédit.
     */
    public String cashDiscrepancyAccount;

    public String cashDiscrepancyAccount() {
        return cashDiscrepancyAccount == null || cashDiscrepancyAccount.isBlank()
                ? "658800" : cashDiscrepancyAccount;
    }

    /**
     * La collecte se comptabilise en mandat, sans charge ni produit.
     *
     * <p>Une coopérative n'achète pas à ses membres, elle collecte pour
     * leur compte : elle avance l'argent, expédie la matière, et déduit
     * sa commission du règlement qu'elle reçoit. Passer la collecte en
     * charge d'achat ferait apparaître au compte de résultat un achat
     * qui n'en est pas un, avec les conséquences fiscales qui suivent
     * (arbitré par l'expert-comptable le 29/09/2026).</p>
     *
     * <p>Actif, la contrepartie du reçu quitte la classe 6 pour le
     * compte d'avances de collecte. Rien d'autre ne change : la dette
     * envers le producteur, son règlement, le stock et le coût moyen
     * suivent le même chemin qu'avant.</p>
     *
     * <p>Défaut faux : une structure qui achète réellement pour la
     * revendre tient une charge d'achat, et c'est le cas général.</p>
     */
    public Boolean collectionOnBehalf;

    public boolean collectionOnBehalf() {
        return collectionOnBehalf != null && collectionOnBehalf;
    }

    /**
     * Compte d'avances de collecte, contrepartie du reçu en mandat.
     *
     * <p>Défaut « 471100 », débiteurs divers. Il porte ce que la
     * structure a avancé pour le compte du donneur d'ordre, et s'éteint
     * au règlement que celui-ci verse. Paramétrable : chaque structure
     * ouvre ses comptes dans son propre plan.</p>
     */
    public String collectionAdvanceAccount;

    public String collectionAdvanceAccount() {
        return collectionAdvanceAccount == null || collectionAdvanceAccount.isBlank()
                ? "471100" : collectionAdvanceAccount;
    }

    /**
     * Compte de la commission de collecte. Défaut « 706100 ».
     *
     * <p>Services vendus : en mandat, c'est le seul produit de la
     * structure sur la collecte, et le seul montant imposable. Le reste
     * du décompte éteint les avances.</p>
     */
    public String collectionCommissionAccount;

    public String collectionCommissionAccount() {
        return collectionCommissionAccount == null || collectionCommissionAccount.isBlank()
                ? "706100" : collectionCommissionAccount;
    }

    /** Compte de dette envers les producteurs (reliquats). Défaut « 401100 ». */
    public String producerPayableAccount;

    public String producerPayableAccount() {
        return producerPayableAccount == null || producerPayableAccount.isBlank()
                ? "401100" : producerPayableAccount;
    }

    /**
     * Compte de dette envers les délégués collecteurs. Défaut « 401200 ».
     *
     * <p>Distinct du compte producteur : une livraison apportée par un
     * délégué est due au délégué, qui a déjà payé le producteur. Les
     * confondre rendrait impossible de dire à qui la coopérative doit
     * l'argent, et le règlement solderait la mauvaise dette.</p>
     */
    public String delegatePayableAccount;

    public String delegatePayableAccount() {
        return delegatePayableAccount == null || delegatePayableAccount.isBlank()
                ? "401200" : delegatePayableAccount;
    }

    /**
     * Racine sous laquelle le compte auxiliaire de chaque sociétaire s'ouvre
     * d'office, à la création de son miroir et à la reprise au démarrage
     * (CPT-36, DEC-59 du 10/11/2026 : 4011100000 en prod, 401100 sur la
     * démo). Sans valeur, rien ne s'ouvre tout seul : le choix de la racine
     * appartient à la structure, pas au logiciel. Pas de valeur par défaut,
     * donc, et {@code null} se lit « pas encore choisie ».
     */
    public String memberSupplierAccountRoot;

    public String memberSupplierAccountRoot() {
        return memberSupplierAccountRoot == null || memberSupplierAccountRoot.isBlank()
                ? null : memberSupplierAccountRoot.trim();
    }

    /** {@code true} : site imposé au reçu ; {@code false} (défaut) : site actif surchargeable. */
    public Boolean producerPurchaseSiteRequired;

    public boolean producerPurchaseSiteRequired() {
        return producerPurchaseSiteRequired != null && producerPurchaseSiteRequired;
    }

    /**
     * Nombre de sacs exigé sur le reçu : les sacs d'origine qu'un
     * chargement emporte se calculent sur lui (Fabrice, 16/11/2026).
     * {@code null} se lit vrai ; une structure qui ne compte pas ses
     * sacs le coupe dans ses paramètres.
     */
    public Boolean producerBagsRequired;

    public boolean producerBagsRequired() {
        return producerBagsRequired == null || producerBagsRequired;
    }

    // ─── Vente de cacao export (backlog NEG-02) ───

    /** Taux de TVA sur la vente cacao export (%). Défaut 0 (exonéré). */
    public java.math.BigDecimal commoditySaleVatRatePct;

    public java.math.BigDecimal commoditySaleVatRatePct() {
        return commoditySaleVatRatePct != null ? commoditySaleVatRatePct : java.math.BigDecimal.ZERO;
    }

    /*
     * Les deux seuils d'humidité qui vivaient ici sont partis au référentiel
     * des seuils de qualité. Ils n'étaient ni lus par un calcul, ni exposés
     * par l'API, et contredisaient ce que l'écran affichait comme la
     * référence : deux valeurs pour une seule notion, dont aucune ne faisait
     * foi.
     */

    // ─── Récolte et potentiel de production (remarques expert 26/08) ───

    /**
     * Ce que désigne le « potentiel » d'une parcelle.
     *
     * <p>{@code CAMPAIGN} (défaut) : une estimation par campagne, qui se
     * ressaisit chaque année. {@code PARCEL} : une capacité stable de la
     * parcelle, qui ne bouge qu'en cas de replantation.</p>
     *
     * <p>La question s'est posée parce que le même mot désigne les deux dans
     * les fichiers du terrain. Elle se règle ici plutôt que par un choix
     * imposé : une coopérative qui replante peu tient une capacité stable,
     * une autre réestime à chaque campagne.</p>
     */
    public String productionPotentialBasis;

    public String productionPotentialBasis() {
        return productionPotentialBasis == null || productionPotentialBasis.isBlank()
                ? "CAMPAIGN" : productionPotentialBasis;
    }

    /**
     * Rappeler le potentiel attendu sur l'écran de saisie d'une récolte.
     *
     * <p>Par défaut vrai : l'agent voit ce qui était attendu de la parcelle
     * en face de ce qu'il saisit. C'est un rappel, jamais un champ à
     * remplir : le potentiel se renseigne sur la parcelle.</p>
     */
    public Boolean showPotentialOnHarvest;

    public boolean showPotentialOnHarvest() {
        return showPotentialOnHarvest == null || showPotentialOnHarvest;
    }

    /**
     * Saisir le poids de cabosses en plus des fèves fraîches.
     *
     * <p>Par défaut vrai. Les deux poids donnent le rendement cabosses vers
     * fèves, indicateur de qualité ; une structure qui ne pèse que les fèves
     * peut masquer le champ, sans que cela touche à la fermentation, qui
     * consomme les fèves fraîches et elles seules.</p>
     */
    public Boolean capturePodsWeight;

    public boolean capturePodsWeight() {
        return capturePodsWeight == null || capturePodsWeight;
    }

    /**
     * Saisir le poids de fèves fraîches à la récolte.
     *
     * <p>Une coopérative d'achat ne pèse rien au champ : le producteur
     * fermente et sèche lui-même, et c'est la fève sèche qui est pesée et
     * payée, au reçu d'achat. Demander un poids que personne ne mesure
     * n'apporte qu'une saisie inventée.</p>
     *
     * <p>Une structure qui fermente elle-même, en revanche, a besoin de ce
     * poids : c'est lui qui part au bac. Le réglage vaut donc pour le
     * modèle d'organisation, pas pour la filière.</p>
     */
    public Boolean captureFreshBeansWeight;

    public boolean captureFreshBeansWeight() {
        return captureFreshBeansWeight == null || captureFreshBeansWeight;
    }

    // ─── Rattachement d'une opération à sa campagne ───

    /**
     * Comment une opération rejoint une campagne.
     *
     * <p>{@code DATE} (défaut) : déduite de la date de l'opération, rien à
     * saisir et aucune erreur possible, y compris sur les opérations
     * passées. {@code MANUAL} : choisie à la saisie, la campagne courante
     * étant proposée.</p>
     */
    public String campaignAssignmentMode;

    public String campaignAssignmentMode() {
        return campaignAssignmentMode == null || campaignAssignmentMode.isBlank()
                ? "DATE" : campaignAssignmentMode;
    }

    // ─── Thème et affichage ───

    public static final String THEME_LIGHT = "LIGHT";
    public static final String THEME_DARK = "DARK";
    public static final String THEME_SYSTEM = "SYSTEM";

    /**
     * Le thème du produit, décidé par la structure pour tous ses comptes.
     *
     * <p>{@code LIGHT} (défaut) : l'apparence d'origine. {@code DARK} :
     * fond sombre, pour les postes installés sous un éclairage faible ou
     * les longues sessions de saisie. {@code SYSTEM} : celui de l'appareil,
     * ce qui laisse chaque poste suivre son propre réglage sans que
     * personne n'ait à choisir deux fois.</p>
     *
     * <p>Le réglage appartient à la structure et non au compte : c'est ce
     * qui a été demandé, et une apparence par personne rendrait toute
     * capture d'écran incomparable d'un poste à l'autre.</p>
     */
    public String themeMode;

    public String themeMode() {
        if (themeMode == null || themeMode.isBlank()) return THEME_LIGHT;
        return switch (themeMode) {
            case THEME_DARK, THEME_SYSTEM -> themeMode;
            default -> THEME_LIGHT;
        };
    }

    public static final String DENSITY_COMFORTABLE = "COMFORTABLE";
    public static final String DENSITY_COMPACT = "COMPACT";

    /**
     * L'espacement des tableaux et des formulaires.
     *
     * <p>{@code COMPACT} resserre les lignes : un magasin qui dépouille
     * deux cents reçus voit plus de lignes d'un coup, là qu'un écran de
     * direction gagne à rester aéré.</p>
     */
    public String uiDensity;

    public String uiDensity() {
        return DENSITY_COMPACT.equals(uiDensity) ? DENSITY_COMPACT : DENSITY_COMFORTABLE;
    }

    // ─── Approbation avant paiement d'une dépense ───

    public static final String EXPENSE_APPROVAL_NONE = "NONE";
    public static final String EXPENSE_APPROVAL_ALL = "ALL";
    public static final String EXPENSE_APPROVAL_SUBSCRIPTIONS = "SUBSCRIPTIONS";
    public static final String EXPENSE_APPROVAL_PETTY_CASH = "PETTY_CASH";

    /**
     * Quelles dépenses passent par une décision avant d'être réglées.
     *
     * <p>Son propre circuit, distinct de celui des règlements aux
     * producteurs et délégués (tranché le 03/10/2026) : une facture
     * d'électricité et un solde de campagne ne se décident ni par les
     * mêmes personnes ni sur les mêmes montants, et un seul réglage pour
     * les deux aurait obligé à choisir le plus contraignant.</p>
     *
     * <p>{@code NONE} par défaut : le règlement reste un geste direct
     * tant que la structure n'a pas posé sa règle.</p>
     */
    public String expenseApprovalScope;

    public String expenseApprovalScope() {
        return expenseApprovalScope == null || expenseApprovalScope.isBlank()
                ? EXPENSE_APPROVAL_NONE : expenseApprovalScope;
    }

    /**
     * Montant à partir duquel l'approbation est exigée.
     *
     * <p>Zéro est une décision, pas une absence : elle veut dire que
     * tout passe par la direction. Confondre les deux retournerait
     * l'intention de la structure qui l'écrit.</p>
     */
    public java.math.BigDecimal expenseApprovalThreshold;

    public java.math.BigDecimal expenseApprovalThreshold() {
        return expenseApprovalThreshold != null
                ? expenseApprovalThreshold : java.math.BigDecimal.ZERO;
    }

    /**
     * Montant à partir duquel un second échelon se prononce.
     *
     * <p>Absent, il n'y a qu'un échelon. C'est le conseil qui tranche
     * au-delà, le directeur en deçà.</p>
     */
    public java.math.BigDecimal expenseGovernanceThreshold;

    public TenantPreferences() {}
}
