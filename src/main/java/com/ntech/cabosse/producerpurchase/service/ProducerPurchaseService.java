package com.ntech.cabosse.producerpurchase.service;

import com.ntech.cabosse.accounting.service.AccountingService;
import com.ntech.cabosse.article.entity.ArticleEntity;
import com.ntech.cabosse.article.entity.ArticleType;
import com.ntech.cabosse.article.repository.ArticleRepository;
import com.ntech.cabosse.campaign.entity.CampaignEntity;
import com.ntech.cabosse.campaign.service.CampaignResolver;
import com.ntech.cabosse.collector.entity.CollectorAdvanceEntity;
import com.ntech.cabosse.collector.entity.CollectorAdvanceStatus;
import com.ntech.cabosse.collector.repository.CollectorAdvanceRepository;
import com.ntech.cabosse.collector.repository.SectionRepository;
import com.ntech.cabosse.members.entity.MemberEntity;
import com.ntech.cabosse.members.dto.MemberFileStatusDto;
import com.ntech.cabosse.members.repository.MemberRepository;
import com.ntech.cabosse.members.service.MemberFileCompleteness;
import com.ntech.cabosse.members.service.MemberPaymentVigilance;
import com.ntech.cabosse.membercredit.entity.MemberCreditEntity;
import com.ntech.cabosse.membercredit.service.MemberCreditService;
import com.ntech.cabosse.producerpurchase.dto.ProducerPurchaseResponseDto;
import com.ntech.cabosse.producerpurchase.dto.ProducerPurchaseUpsertDto;
import com.ntech.cabosse.producerpurchase.dto.CreditImputationDto;
import com.ntech.cabosse.producerpurchase.dto.PurchaseWeighingDto;
import com.ntech.cabosse.producerpurchase.entity.PurchaseWeighing;
import com.ntech.cabosse.producerpurchase.entity.ProducerPurchaseCancellation;
import com.ntech.cabosse.producerpurchase.entity.ProducerPurchaseStatus;
import com.ntech.cabosse.producerpayment.entity.ProducerPaymentEntity;
import com.ntech.cabosse.accounting.entity.PostingSourceType;
import com.ntech.cabosse.stock.entity.StockMovementEntity;
import com.ntech.cabosse.producerpurchase.entity.ProducerPurchaseEntity;
import com.ntech.cabosse.producerpurchase.repository.ProducerPurchaseRepository;
import com.ntech.cabosse.shared.api.PageRequest;
import com.ntech.cabosse.shared.api.Pagination;
import com.ntech.cabosse.shared.audit.AuditEventType;
import com.ntech.cabosse.shared.audit.AuditService;
import com.ntech.cabosse.shared.exception.BusinessException;
import com.ntech.cabosse.shared.exception.ConflictException;
import com.ntech.cabosse.shared.exception.ErrorCode;
import com.ntech.cabosse.shared.exception.NotFoundException;
import com.ntech.cabosse.members.service.MemberFileField;
import com.ntech.cabosse.shared.i18n.Messages;
import com.ntech.cabosse.shared.persistence.IdGenerator;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.stock.dto.MovementInput;
import com.ntech.cabosse.stock.entity.MovementKind;
import com.ntech.cabosse.stock.entity.MovementSource;
import com.ntech.cabosse.stock.service.StockService;
import com.ntech.cabosse.supplier.entity.SupplierEntity;
import com.ntech.cabosse.supplier.repository.SupplierRepository;
import com.ntech.cabosse.tenant.entity.TenantPreferences;
import com.ntech.cabosse.tenant.service.TenantPreferencesLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.jwt.JsonWebToken;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reçu d'achat de matière première au producteur membre (backlog NEG-01).
 *
 * <p>Résout le produit coop vers son article matière première (lien manuel),
 * applique les préférences tenant (prix garanti, montant, poids), poste
 * l'entrée stock au CMUP et l'écriture (601 / trésorerie en direct, 601 /
 * 4091 si rattaché à une avance délégué avec décrément de l'avance).</p>
 */
@ApplicationScoped
public class ProducerPurchaseService {

    @Inject ProducerPurchaseRepository repo;
    @Inject ProducerPurchaseRefService refService;
    @Inject MemberRepository members;
    @Inject SectionRepository sections;
    @Inject ArticleRepository articles;
    @Inject CampaignResolver campaignResolver;
    @Inject CollectorAdvanceRepository advances;
    @Inject SupplierRepository suppliers;
    @Inject com.ntech.cabosse.members.service.ProducerRefKeyService producerRefKeys;
    @Inject MemberCreditService memberCredits;
    @Inject com.ntech.cabosse.suppliercategory.service.SupplierMarginResolver marginResolver;
    @Inject com.ntech.cabosse.suppliercategory.repository.SupplierCategoryRepository supplierCategories;
    @Inject StockService stockService;
    @Inject AccountingService accounting;
    @Inject TenantPreferencesLookup preferences;
    @Inject TenantContext tenantContext;
    @Inject AuditService audit;
    @Inject IdGenerator idGenerator;
    @Inject JsonWebToken jwt;
    @Inject com.ntech.cabosse.producerpayment.repository.ProducerPaymentRepository producerPayments;
    @Inject com.ntech.cabosse.stock.repository.StockItemRepository stockItems;
    @Inject com.ntech.cabosse.stock.repository.StockMovementRepository stockMovements;

    // ─── Lecture ────────────────────────────────────────────────────

    public Pagination<ProducerPurchaseResponseDto> page(String q, UUID campaignId,
                                                        UUID memberId, PageRequest pr) {
        long total = repo.countSearch(q, campaignId, memberId);
        var sort = ProducerPurchaseRepository.SORTABLE.resolve(pr);
        List<ProducerPurchaseResponseDto> items = repo
                .search(q, campaignId, memberId, pr.skip(), pr.perPage(), sort)
                .stream().map(ProducerPurchaseResponseDto::from).toList();
        // Le tri renvoyé est celui qui a servi, pas celui qui a été
        // demandé : un écran plus ancien que le serveur doit afficher
        // la vérité, pas sa demande.
        return Pagination.of(total, pr, sort.names(), sort.order(),
                new java.util.HashMap<>(), items);
    }


    /** Toutes les lignes du filtre courant, pour l'export. */
    public List<ProducerPurchaseResponseDto> listForExport(String q, UUID campaignId, UUID memberId) {
        return repo.search(q, campaignId, memberId, 0, Integer.MAX_VALUE)
                .stream().map(ProducerPurchaseResponseDto::from).toList();
    }

    public ProducerPurchaseResponseDto getById(UUID id) {
        return ProducerPurchaseResponseDto.from(loadOrFail(id));
    }

    // ─── Création (reçu) ────────────────────────────────────────────

    public ProducerPurchaseResponseDto create(ProducerPurchaseUpsertDto p) {
        TenantPreferences prefs = preferences.current();

        // Un reçu a une contrepartie et une seule : le producteur par sa
        // fiche, ou le fournisseur qui a apporté la matière quand le
        // document ne nomme personne (12/10/2026). Les contrôles de
        // dossier producteur ne valent que pour la première : il n'y a
        // pas d'enquête de ménage à exiger d'un fournisseur.
        MemberEntity m = p.memberId() == null ? null
                : members.findById(p.memberId()).orElseThrow(
                        () -> new NotFoundException(
                                Messages.msg("m.ppu-producer-not-found", p.memberId())));
        SupplierEntity apporteur = null;
        if (m == null) {
            if (p.supplierId() == null && p.delegateSupplierId() == null) {
                throw new BusinessException(Messages.msg("m.ppu-counterparty-required"));
            }
            if (p.supplierId() != null) {
                apporteur = suppliers.findById(p.supplierId()).orElseThrow(
                        () -> new NotFoundException(
                                Messages.msg("m.ppu-supplier-not-found", p.supplierId())));
            }
        }
        if (m != null) {
            ensureProducerFileUsable(prefs, m, p.date());
            if (prefs.requireProducerPaymentVigilance()) {
                MemberPaymentVigilance.check(m,
                        p.paymentMethod() != null ? p.paymentMethod().name() : null,
                        producerRefKeys.identityProofTypeNames());
            }
        }

        ArticleEntity article = articles.findById(p.articleId()).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.ach-article-not-found", p.articleId())));
        if (!article.purchasable) {
            throw new BusinessException(Messages.msg("m.ppu-article-not-purchasable", article.name));
        }

        // Un reçu officiel ne couvre qu'une opération : un numéro réutilisé
        // est le déguisement classique d'un détournement. Contrôlé ici,
        // avant tout effet de bord ; l'index unique posé par M062 ferme la
        // course résiduelle entre deux saisies simultanées.
        String officialReceipt = blankToNull(p.officialReceiptRef());
        if (officialReceipt != null) {
            repo.findByOfficialReceipt(officialReceipt).ifPresent(existing -> {
                throw new ConflictException(ErrorCode.DUPLICATE_RECEIPT,
                        Messages.msg("m.ppu-receipt-duplicate", officialReceipt, existing.ref));
            });
        }

        // Rattachement par la date du reçu, pas par le jour de la saisie :
        // un reçu de campagne principale ressaisi en avril restait sinon
        // compté dans la campagne intermédiaire.
        CampaignEntity campaign = campaignResolver.resolveOptionalForDate(p.date(), p.campaignId());

        BigDecimal weight = resolveWeight(prefs, p);
        if (prefs.producerBagsRequired()) {
            Integer bags = bagsFromWeighings(weighingsOf(p.weighings()), p.nbSacs());
            if (bags == null || bags <= 0) {
                throw new BusinessException(Messages.msg("m.ppu-bags-required"));
            }
        }
        BigDecimal price = resolvePrice(prefs, p, campaign);
        BigDecimal amount = resolveAmount(prefs, p, weight, price);

        UUID siteId = p.siteId();
        if (siteId == null) {
            throw new BusinessException(Messages.msg("m.ppu-stock-site-required"));
        }

        // Délégué rattaché : son compte courant porte le reçu. Aucun
        // plafond ici — il livre souvent plus que ce qu'il a reçu, et la
        // coopérative lui doit alors la différence jusqu'au décompte de
        // fin de campagne.
        SupplierEntity delegate = null;
        if (p.delegateSupplierId() != null) {
            delegate = suppliers.findById(p.delegateSupplierId()).orElseThrow(
                    () -> new NotFoundException(Messages.msg("m.ppu-delegate-not-found", p.delegateSupplierId())));
            if (!delegate.collector) {
                throw new BusinessException(Messages.msg("m.ppu-not-collector", delegate.name));
            }
        }
        // L'apporteur est le délégué quand il y en a un, sinon le
        // producteur par sa fiche fournisseur miroir. C'est lui qui porte
        // la catégorie de reprise, et donc les conditions appliquées.
        SupplierEntity carrier = delegate != null ? delegate
                : m != null
                        ? (m.supplierId != null ? suppliers.findById(m.supplierId).orElse(null) : null)
                        : apporteur;
        var categoryOfCarrier = carrier != null
                ? supplierCategories.findById(carrier.categoryId).orElse(null) : null;
        // La rémunération reste attachée au délégué : un producteur qui
        // livre en direct est payé au prix, sans intermédiaire à
        // rétribuer. La catégorie sert alors au classement seul.
        BigDecimal margin = delegate != null
                ? marginResolver.resolve(prefs, delegate, categoryOfCarrier,
                        campaign != null ? campaign.id : null)
                        .on(weight, amount)
                : BigDecimal.ZERO;
        // Mise en compte : ce que la coopérative retient au délégué, par
        // kilo livré. Symétrique de la marge, qu'elle lui verse. Le taux
        // est celui de sa fiche, figé ici pour que les états d'une
        // campagne close ne bougent plus.
        BigDecimal retention = delegate != null && delegate.collectorRetentionPerKg != null
                ? delegate.collectorRetentionPerKg.multiply(weight).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        // Retenues décidées sur les crédits du producteur. Une retenue
        // n'est pas un impayé : la livraison est intégralement soldée, une
        // part en espèces, l'autre en remboursement de dette. Elle réduit
        // donc le versement quel que soit le paramétrage du paiement
        // partiel.
        List<CreditImputationDto> imputations =
                p.creditImputations() == null ? List.of()
                        : p.creditImputations().stream().filter(java.util.Objects::nonNull).toList();
        if (m == null && !imputations.isEmpty()) {
            // Une retenue se prélève sur les crédits d'un producteur
            // nommé : sans fiche, il n'y a rien à rembourser.
            throw new BusinessException(Messages.msg("m.ppu-credit-needs-producer"));
        }
        BigDecimal creditImputed = imputations.stream()
                .map(CreditImputationDto::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (creditImputed.compareTo(amount) > 0) {
            throw new BusinessException(ErrorCode.CREDIT_INSUFFICIENT,
                    Messages.msg("m.ppu-credit-exceeds-amount",
                            String.valueOf(creditImputed), String.valueOf(amount)));
        }
        BigDecimal payable = amount.subtract(creditImputed);
        // Différé : rien n'a été versé, la dette reste entière (DEC-58).
        BigDecimal paid = Boolean.TRUE.equals(p.deferredPayment())
                ? BigDecimal.ZERO : resolvePaid(prefs, p, payable);

        Instant now = Instant.now();
        ProducerPurchaseEntity e = new ProducerPurchaseEntity();
        e.id = idGenerator.newId();
        e.ref = refService.next();
        e.date = p.date();
        if (m != null) {
            e.memberId = m.id;
            e.producerName = m.name;
            e.producerCode = m.code;
            e.producerExternalCode = externalCodeFor(m, p.producerExternalCode(), prefs);
            e.village = m.village;
            e.producerPhone = m.phone;
            e.sectionId = m.sectionId;
            e.sectionName = m.sectionId != null
                    ? sections.findById(m.sectionId).map(s -> s.name).orElse(null) : null;
        } else if (delegate == null) {
            // Le nom du producteur reste vide plutôt que de recopier celui
            // de l'apporteur : recopié, il ferait apparaître ces
            // livraisons dans les apports personnels du fournisseur.
            e.supplierId = apporteur.id;
            e.supplierName = apporteur.name;
            e.sectionId = apporteur.sectionId;
        }
        e.articleId = article.id;
        e.articleCode = article.code;
        e.articleName = article.name;
        e.articleUnit = article.unit;
        e.siteId = siteId;
        e.campaignId = campaign != null ? campaign.id : null;
        e.campaignYear = campaign != null ? campaign.campaignYear : null;
        e.truckNumber = blankToNull(p.truckNumber());
        e.weighings = weighingsOf(p.weighings());
        e.nbSacs = bagsFromWeighings(e.weighings, p.nbSacs());
        e.weightKg = weight;
        e.guaranteedPricePerKg = price;
        e.amount = amount;
        e.officialReceiptRef = officialReceipt;
        e.amountPaid = paid;
        e.creditImputed = creditImputed;
        e.paymentMethod = p.paymentMethod();
        e.bankAccountId = p.bankAccountId();
        e.paymentRef = blankToNull(p.paymentRef());
        e.deliveryRef = blankToNull(p.deliveryRef());
        // Le statut écrit sur le document d'origine, quand il y en a
        // un : le registre l'affichera à la place du statut déduit.
        e.counterpartyStatus = blankToNull(p.counterpartyStatus());
        if (categoryOfCarrier != null) {
            e.supplierCategoryId = categoryOfCarrier.id;
            e.supplierCategoryName = categoryOfCarrier.name;
        }
        if (delegate != null) {
            e.delegateSupplierId = delegate.id;
            e.delegateName = delegate.name;
            e.delegateMargin = margin;
            e.delegateRetention = retention;
            e.payerName = delegate.name;
        } else if (p.payerMemberId() != null) {
            e.payerMemberId = p.payerMemberId();
            e.payerName = members.findById(p.payerMemberId()).map(x -> x.name).orElse(blankToNull(p.payerName()));
        } else {
            e.payerName = blankToNull(p.payerName());
        }
        e.createdAt = now;
        e.updatedAt = now;
        e.createdBy = safeUserId();
        e.createdByEmail = actor();

        // 0) Le reçu est posé AVANT tout effet de bord. C'est lui qui porte
        //    l'unicité du numéro officiel : en le posant en premier, une
        //    saisie concurrente perd la course ici, alors qu'aucune avance
        //    n'a été imputée, aucune écriture passée, aucun stock bougé.
        //    Auparavant l'insertion venait en dernier, et la perdante
        //    laissait derrière elle une pièce comptable et un mouvement de
        //    stock orphelins, que le code assumait sans pouvoir les
        //    reprendre.
        try {
            repo.insert(e);
        } catch (com.mongodb.MongoWriteException dup) {
            if (com.mongodb.ErrorCategory.fromErrorCode(dup.getError().getCode())
                    != com.mongodb.ErrorCategory.DUPLICATE_KEY) {
                throw dup;
            }
            throw new ConflictException(ErrorCode.DUPLICATE_RECEIPT,
                    Messages.msg("m.ppu-receipt-duplicate-race", officialReceipt));
        }

        // 1) Imputation des avances du délégué, BORNÉE par leur solde
        //    (visuel expert du 11/09/2026) : le reçu et sa rémunération
        //    consomment les avances ouvertes de la plus ancienne à la
        //    plus récente, jamais au-delà. L'excédent d'une livraison
        //    reste dû au compte fournisseur et se règle par la
        //    trésorerie, pas par un compte d'avance créditeur.
        record TakenAdvance(java.util.UUID advanceId, BigDecimal taken) {}
        // La part retenue sur les crédits du producteur ne passe pas par
        // l'avance : seul le reste de la livraison, plus la rémunération,
        // peut s'y imputer.
        BigDecimal toClear = amount.subtract(creditImputed).max(BigDecimal.ZERO).add(margin);
        List<TakenAdvance> takes = new java.util.ArrayList<>();
        BigDecimal clearedTotal = BigDecimal.ZERO;
        if (delegate != null) {
            for (CollectorAdvanceEntity adv : advances.listOpenByDelegate(delegate.id)) {
                if (clearedTotal.compareTo(toClear) >= 0) break;
                BigDecimal got = advances.takeUpTo(adv.id, toClear.subtract(clearedTotal));
                if (got.signum() > 0) {
                    takes.add(new TakenAdvance(adv.id, got));
                    clearedTotal = clearedTotal.add(got);
                    if (e.collectorAdvanceId == null) e.collectorAdvanceId = adv.id;
                }
            }
            // La rémunération s'impute après la livraison : ce que le
            // plafond laisse passer va d'abord à la matière.
            BigDecimal clearedAmount = clearedTotal.min(
                    amount.subtract(creditImputed).max(BigDecimal.ZERO));
            e.amountPaid = clearedAmount;
            e.marginImputed = clearedTotal.subtract(clearedAmount);
        }
        Runnable undoTakes = () -> {
            for (TakenAdvance take : takes) {
                advances.creditBack(take.advanceId(), take.taken());
            }
        };

        // 1 bis) Retenues sur les crédits : décrément atomique par
        //    engagement, avant l'écriture, pour qu'un solde insuffisant
        //    arrête l'opération avant tout effet de bord.
        List<MemberCreditEntity> imputedCredits = new java.util.ArrayList<>();
        try {
            for (CreditImputationDto imputation : imputations) {
                imputedCredits.add(memberCredits.impute(
                        imputation.creditId(), imputation.amount(), m.id));
            }
        } catch (RuntimeException ex) {
            for (int i = 0; i < imputedCredits.size(); i++) {
                memberCredits.creditBack(imputedCredits.get(i).id, imputations.get(i).amount());
            }
            undoTakes.run();
            repo.deleteById(e.id);
            throw ex;
        }

        // 2) Écriture EN PREMIER : échoue tôt (période close, pièce déséquilibrée)
        //    avant tout mouvement de stock. En cas d'échec, on recrédite l'avance.
        //    En mode MANUAL (DEC-36, V2 de l'expert), la livraison attend le
        //    clic « Comptabiliser maintenant » du comptable : le stock et le
        //    compte courant sont constatés, la pièce seule diffère.
        if (TenantPreferences.RECEIPT_ACCOUNTING_MANUAL.equals(prefs.receiptAccountingMode())) {
            e.accountingStatus = "PENDING";
        } else {
            try {
                postPurchaseAccounting(e, prefs, article, delegate);
                e.accountingStatus = "POSTED";
            } catch (RuntimeException ex) {
                undoTakes.run();
                for (int i = 0; i < imputedCredits.size(); i++) {
                    memberCredits.creditBack(imputedCredits.get(i).id, imputations.get(i).amount());
                }
                repo.deleteById(e.id);
                throw ex;
            }
        }

        // 3) Entrée de stock au coût du reçu (montant ÷ poids), datée du reçu.
        //    Rattaché à un délégué, le bordereau fait lot : selon la préférence
        //    tenant, son coût s'impose au CMUP au lieu d'être pondéré.
        BigDecimal unitCost = amount.divide(weight, 6, RoundingMode.HALF_UP);
        boolean replaceCmup = delegate != null && prefs.collectorDeliveryReplacesCmup();
        String lotRef = e.deliveryRef != null ? e.deliveryRef : e.ref;
        stockService.applyMovement(new MovementInput(
                article.id, siteId, MovementKind.IN, weight, unitCost,
                MovementSource.PRODUCER_PURCHASE, e.ref, e.id, null,
                "Achat producteur " + e.counterpartyName(), null,
                p.date().atStartOfDay(java.time.ZoneOffset.UTC).toInstant(),
                false, lotRef, replaceCmup));
        e.movementRef = e.ref;

        // Le reçu existe déjà : on n'y ajoute que les références produites
        // en chemin (pièce comptable, mouvement de stock).
        repo.replace(e);

        // Journal des retenues, une fois la livraison acquise : elle est la
        // pièce que le producteur peut venir contester.
        for (int i = 0; i < imputedCredits.size(); i++) {
            memberCredits.recordImputation(imputedCredits.get(i), e.id, e.ref, e.date,
                    imputations.get(i).amount(), imputations.get(i).notes());
        }

        audit.event(AuditEventType.PRODUCER_PURCHASE_CREATED)
                .actorEmail(actor())
                .target("producer_purchase", e.id.toString(), e.ref)
                .tenant(tenantContext.tenantId(), null)
                .description("Achat producteur " + e.ref + " : " + e.counterpartyName()
                        + " · " + weight + " kg " + e.articleName + " (" + amount + ")")
                .record();

        return ProducerPurchaseResponseDto.from(e);
    }

    /**
     * L'écriture du reçu, construite depuis l'entité seule : la même pour
     * la comptabilisation immédiate et pour le clic différé du comptable,
     * un seul chemin d'écriture pour que les deux modes rendent la même
     * pièce.
     */
    /** Le compte de créance du producteur : nominatif de la fiche, sinon le collectif. */
    private String memberAdvanceAccountFor(ProducerPurchaseEntity e, TenantPreferences prefs) {
        return members.findById(e.memberId)
                .map(m -> m.advanceAccount)
                .filter(a -> a != null && !a.isBlank())
                .map(String::trim)
                .orElse(prefs.memberCreditAccount());
    }

    private void postPurchaseAccounting(ProducerPurchaseEntity e, TenantPreferences prefs,
                                        ArticleEntity article, SupplierEntity delegate) {
        BigDecimal amount = nz(e.amount);
        BigDecimal paid = e.amountPaid != null ? e.amountPaid : amount;
        BigDecimal creditImputed = nz(e.creditImputed);
        BigDecimal margin = nz(e.delegateMargin);

        // Le schéma de l'expert (DEC-42) : la livraison passe en totalité
        // au compte fournisseur du bénéficiaire, puis chaque règlement la
        // solde sur la même pièce. Le compte d'avance crédité est le
        // nominatif de la fiche quand elle en porte un, le même que le
        // décaissement a débité, sans quoi la balance individuelle ne se
        // solde jamais.
        String delegateAdvanceAccount = delegate != null
                && delegate.advanceAccount != null && !delegate.advanceAccount.isBlank()
                ? delegate.advanceAccount.trim()
                : prefs.collectorAdvanceAccount();
        String beneficiary = e.payeeName();
        // Le fournisseur apporteur a son propre compte auxiliaire, sous son
        // collectif : sans quoi sa balance individuelle ne se solderait
        // jamais, le règlement débitant un compte que le reçu n'a pas
        // crédité.
        String payableAccount = delegate != null ? prefs.delegatePayableAccount()
                : e.memberId != null
                        ? accounting.memberPayableAccount(e.memberId, prefs.producerPayableAccount())
                : e.supplierId != null ? accounting.supplierAccount(e.supplierId)
                : prefs.producerPayableAccount();
        AccountingService.PurchaseLeg payable = new AccountingService.PurchaseLeg(
                payableAccount, "Livraison " + e.ref + " due à " + beneficiary, amount);

        List<AccountingService.SettlementLine> settlements = new java.util.ArrayList<>();
        if (delegate != null) {
            // Visuel expert du 11/09/2026 : le débit du 401 porte la
            // livraison ; l'apurement du 409 est borné par les avances
            // (cas 2), et l'excédent reste au crédit du 401 (cas 1),
            // dû au délégué, réglé plus tard par la trésorerie.
            BigDecimal clearedAmount = nz(e.amountPaid);
            BigDecimal clearedMargin = nz(e.marginImputed);
            BigDecimal excess = amount.subtract(clearedAmount).subtract(creditImputed);
            if (clearedAmount.signum() > 0 || clearedMargin.signum() > 0
                    || creditImputed.signum() > 0) {
                settlements.add(new AccountingService.SettlementLine(true,
                        payable.account(), "Livraison " + e.ref, amount));
                if (clearedAmount.signum() > 0) {
                    settlements.add(new AccountingService.SettlementLine(false,
                            delegateAdvanceAccount,
                            "Apurement avance " + delegate.name, clearedAmount));
                }
                if (creditImputed.signum() > 0) {
                    settlements.add(new AccountingService.SettlementLine(false,
                            memberAdvanceAccountFor(e, prefs),
                            "Remboursement crédit " + e.producerName, creditImputed));
                }
                if (excess.signum() > 0) {
                    settlements.add(new AccountingService.SettlementLine(false,
                            payable.account(),
                            "Reliquat dû à " + delegate.name
                                    + " au-delà des avances", excess));
                }
                if (clearedMargin.signum() > 0) {
                    settlements.add(new AccountingService.SettlementLine(true,
                            payable.account(),
                            "Rémunération imputée sur avance " + delegate.name,
                            clearedMargin));
                    settlements.add(new AccountingService.SettlementLine(false,
                            delegateAdvanceAccount,
                            "Rémunération imputée sur avance " + delegate.name,
                            clearedMargin));
                }
            }
        } else {
            if (paid.signum() > 0) {
                String treasury = accounting.treasuryAccountFor(e.paymentMethod, e.bankAccountId);
                settlements.add(new AccountingService.SettlementLine(true,
                        payable.account(), "Règlement achat " + e.ref, paid));
                settlements.add(new AccountingService.SettlementLine(false,
                        treasury, "Règlement achat " + e.ref, paid));
            }
            if (creditImputed.signum() > 0) {
                settlements.add(new AccountingService.SettlementLine(true,
                        payable.account(), "Remboursement crédit " + e.producerName, creditImputed));
                settlements.add(new AccountingService.SettlementLine(false,
                        memberAdvanceAccountFor(e, prefs),
                        "Remboursement crédit " + e.producerName, creditImputed));
            }
        }
        // Le solde du compte fournisseur qui reste après la pièce de
        // solde est le reliquat réellement dû, visible à l'échéancier.

        AccountingService.PurchaseLeg marginCharge = null;
        if (margin.signum() > 0 && delegate != null) {
            marginCharge = new AccountingService.PurchaseLeg(
                    prefs.delegateMarginAccount(), "Rémunération délégué " + delegate.name, margin);
        }
        // La mise en compte est l'autre moitié de ce que le délégué gagne :
        // la coopérative la retient au lieu de la lui verser, et elle vient
        // en diminution de l'avance qu'il doit encore justifier. Même
        // charge que la part payée, contrepartie différente (note de
        // l'expert du 09/10/2026, qui lève la question laissée ouverte).
        AccountingService.PurchaseLeg retentionCharge = null;
        BigDecimal retention = nz(e.delegateRetention);
        if (retention.signum() > 0 && delegate != null) {
            retentionCharge = new AccountingService.PurchaseLeg(
                    delegateAdvanceAccount, "Mise en compte " + delegate.name, retention);
        }
        accounting.postFromProducerPurchase(e.id, e.ref, article.id, parseType(article.type),
                        article.name, amount, e.date, payable, marginCharge, retentionCharge,
                        settlements, beneficiary)
                .ifPresent(piece -> e.pieceRef = piece.ref);
    }

    /**
     * Le clic « Comptabiliser maintenant » du comptable (DEC-36, V2) :
     * il a consulté le compte du fournisseur, il est d'accord avec la
     * livraison, l'écriture part. Un reçu annulé ou déjà comptabilisé
     * n'a rien à passer.
     */
    public ProducerPurchaseResponseDto postAccounting(UUID id) {
        ProducerPurchaseEntity e = loadOrFail(id);
        if (e.isCancelled()) {
            throw new BusinessException(Messages.msg("m.ppu-already-cancelled", e.ref));
        }
        if (!"PENDING".equals(e.accountingStatusOrPosted())) {
            throw new BusinessException(Messages.msg("m.ppu-already-posted", e.ref));
        }
        TenantPreferences prefs = preferences.current();
        ArticleEntity article = articles.findById(e.articleId).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.ach-article-not-found", e.articleId)));
        SupplierEntity delegate = e.delegateSupplierId != null
                ? suppliers.findById(e.delegateSupplierId).orElse(null) : null;

        postPurchaseAccounting(e, prefs, article, delegate);
        e.accountingStatus = "POSTED";
        e.accountingPostedAt = Instant.now();
        e.accountingPostedByEmail = actor();
        e.updatedAt = e.accountingPostedAt;
        repo.replace(e);

        audit.event(AuditEventType.PRODUCER_PURCHASE_CREATED)
                .actorEmail(actor())
                .target("producer_purchase", e.id.toString(), e.ref)
                .tenant(tenantContext.tenantId(), null)
                .description("Livraison " + e.ref + " comptabilisée : "
                        + e.payeeName()
                        + " (" + nz(e.amount) + " " + Messages.currencyLabel() + ")")
                .record();
        return ProducerPurchaseResponseDto.from(e);
    }

    /** Les livraisons qui attendent le comptable, la plus ancienne d'abord. */
    public Pagination<ProducerPurchaseResponseDto> pendingAccounting(PageRequest pr) {
        long total = repo.countPendingAccounting();
        List<ProducerPurchaseResponseDto> items = repo
                .listPendingAccounting(pr.skip(), pr.perPage())
                .stream().map(ProducerPurchaseResponseDto::from).toList();
        return Pagination.of(total, pr, new String[]{"date"}, "asc",
                new java.util.HashMap<>(), items);
    }

    // ─── Résolutions paramétrables ──────────────────────────────────

    private BigDecimal resolveWeight(TenantPreferences prefs, ProducerPurchaseUpsertDto p) {
        // Les pesées du bordereau priment sur tout mode de poids : quand
        // la bascule a parlé, ni la saisie directe ni le forfait par sac
        // n'ont voix au chapitre (CE-183).
        if (p.weighings() != null && !p.weighings().isEmpty()) {
            return weightFromWeighings(p.weighings());
        }
        BigDecimal weight;
        if (TenantPreferences.PRODUCER_WEIGHT_FROM_BAGS.equals(prefs.producerWeightMode())) {
            if (p.nbSacs() == null || prefs.producerStandardBagKg == null) {
                throw new BusinessException(Messages.msg("m.ppu-weight-from-bags-required"));
            }
            weight = prefs.producerStandardBagKg.multiply(BigDecimal.valueOf(p.nbSacs()));
        } else {
            weight = p.weightKg();
        }
        if (weight == null || weight.signum() <= 0) {
            throw new BusinessException(Messages.msg("m.ppu-weight-required"));
        }
        return weight;
    }

    /**
     * Somme des nets du bordereau, chaque pesée vérifiée : le net vaut
     * brut moins décote quand il n'est pas saisi, et ne dépasse jamais le
     * brut quand il l'est, la bascule ne créant pas de matière.
     */
    private BigDecimal weightFromWeighings(List<PurchaseWeighingDto> weighings) {
        BigDecimal total = BigDecimal.ZERO;
        for (PurchaseWeighingDto w : weighings) {
            BigDecimal deduction = deductionOf(w);
            if (deduction.compareTo(w.grossKg()) > 0) {
                throw new BusinessException(Messages.msg("m.ppu-weighing-deduction-exceeds-gross",
                        String.valueOf(deduction), String.valueOf(w.grossKg())));
            }
            BigDecimal net = w.netKg() != null ? w.netKg() : w.grossKg().subtract(deduction);
            if (net.compareTo(w.grossKg()) > 0) {
                throw new BusinessException(Messages.msg("m.ppu-weighing-net-exceeds-gross",
                        String.valueOf(net), String.valueOf(w.grossKg())));
            }
            total = total.add(net);
        }
        if (total.signum() <= 0) {
            throw new BusinessException(Messages.msg("m.ppu-weight-required"));
        }
        return total;
    }

    /**
     * La décote d'une pesée : saisie, elle fait foi ; sinon le nombre de
     * sacs, un kilo de tare par sac, la règle du carnet (DEC-34).
     */
    private static BigDecimal deductionOf(PurchaseWeighingDto w) {
        if (w.deductionKg() != null) return w.deductionKg();
        if (w.bagsCount() != null) return BigDecimal.valueOf(w.bagsCount());
        return BigDecimal.ZERO;
    }

    /** Les pesées telles qu'elles seront écrites, nets résolus. */
    private List<PurchaseWeighing> weighingsOf(List<PurchaseWeighingDto> weighings) {
        if (weighings == null || weighings.isEmpty()) return null;
        List<PurchaseWeighing> out = new java.util.ArrayList<>(weighings.size());
        for (PurchaseWeighingDto w : weighings) {
            PurchaseWeighing entity = new PurchaseWeighing();
            entity.grossKg = w.grossKg();
            entity.bagsCount = w.bagsCount();
            entity.deductionKg = deductionOf(w);
            entity.netKg = w.netKg() != null ? w.netKg() : w.grossKg().subtract(entity.deductionKg);
            out.add(entity);
        }
        return out;
    }

    /** Les sacs du reçu : la somme des pesées quand elles les portent. */
    private static Integer bagsFromWeighings(List<PurchaseWeighing> weighings, Integer fallback) {
        if (weighings == null || weighings.stream().noneMatch(w -> w.bagsCount != null)) {
            return fallback;
        }
        return weighings.stream()
                .map(w -> w.bagsCount != null ? w.bagsCount : 0)
                .reduce(0, Integer::sum);
    }

    private BigDecimal resolvePrice(TenantPreferences prefs, ProducerPurchaseUpsertDto p, CampaignEntity campaign) {
        BigDecimal price;
        if (TenantPreferences.PRODUCER_PRICE_MANUAL.equals(prefs.producerPriceSource())) {
            price = p.guaranteedPricePerKg();
        } else {
            price = p.guaranteedPricePerKg() != null
                    ? p.guaranteedPricePerKg()
                    : (campaign != null ? campaign.basePricePerKg : null);
        }
        if (price == null || price.signum() < 0) {
            throw new BusinessException(Messages.msg("m.ppu-price-required"));
        }
        return price;
    }

    private BigDecimal resolveAmount(TenantPreferences prefs, ProducerPurchaseUpsertDto p,
                                     BigDecimal weight, BigDecimal price) {
        BigDecimal amount;
        if (TenantPreferences.PRODUCER_AMOUNT_MANUAL.equals(prefs.producerAmountMode())) {
            amount = p.amount();
        } else {
            amount = weight.multiply(price);
        }
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessException(Messages.msg("m.ppu-amount-required"));
        }
        return amount;
    }

    // ─── Helpers ────────────────────────────────────────────────────

    /**
     * Garde optionnelle sur le dossier producteur (backlog MEM-11).
     * Désactivée par défaut : une structure qui démarre sa collecte n'a pas
     * encore de dossiers complets. Activée, elle empêche de payer un
     * producteur dont l'identité n'est pas établie ou dont l'enquête est
     * périmée, et dit précisément ce qui manque.
     */
    private void ensureProducerFileUsable(TenantPreferences prefs, MemberEntity m,
                                          java.time.LocalDate operationDate) {
        if (!prefs.blockProducerPurchaseOnIncompleteFile()) return;
        int validityMonths = prefs.producerFileValidityMonths();
        // La péremption se juge à la date de l'achat, pas à celle du
        // traitement : une saisie de terrain synchronisée après l'échéance
        // du dossier reste valable si le dossier l'était au moment des
        // faits.
        MemberFileStatusDto status = MemberFileCompleteness.evaluate(m, validityMonths,
                producerRefKeys.identityProofTypeNames(),
                operationDate != null ? operationDate : java.time.LocalDate.now());
        if (status.expired()) {
            throw new BusinessException(ErrorCode.PRODUCER_FILE_INCOMPLETE,
                    Messages.msg("m.ppu-producer-file-expired", m.name, status.expiresAt()));
        }
        if (!status.missingFieldCodes().isEmpty()) {
            // Le message était traduit mais y interpolait des intitulés
            // français figés : en anglais, il sortait à moitié dans chaque
            // langue. Les champs se libellent maintenant comme la phrase
            // qui les porte.
            String fields = status.missingFieldCodes().stream()
                    .map(code -> Messages.msg(MemberFileField.valueOf(code).messageKey()))
                    .collect(java.util.stream.Collectors.joining(", "));
            throw new BusinessException(ErrorCode.PRODUCER_FILE_INCOMPLETE,
                    Messages.msg("m.ppu-producer-file-incomplete", m.name, fields));
        }
    }

    /**
     * Code externe à recopier sur le reçu. Un producteur en cumule souvent
     * plusieurs (carte filière, programme de certification) : recopier le
     * premier venu ferait figurer un numéro que l'administration ne
     * reconnaît pas. Ordre : le code porté par le document, sinon celui du
     * type déclaré comme référence par le tenant, sinon le premier connu.
     */
    private static String externalCodeFor(MemberEntity m, String fromDocument,
                                          TenantPreferences prefs) {
        if (m.externalProducerCodes == null || m.externalProducerCodes.isEmpty()) return null;
        String provided = blankToNull(fromDocument);
        if (provided != null) {
            for (var c : m.externalProducerCodes) {
                if (c.number != null && c.number.trim().equalsIgnoreCase(provided)) {
                    return c.number.trim();
                }
            }
        }
        String referenceType = blankToNull(prefs.producerReferenceCodeType);
        if (referenceType != null) {
            for (var c : m.externalProducerCodes) {
                if (c.type != null && c.number != null && !c.number.isBlank()
                        && c.type.trim().equalsIgnoreCase(referenceType)) {
                    return c.number.trim();
                }
            }
        }
        return m.externalProducerCodes.stream()
                .filter(c -> c.number != null && !c.number.isBlank())
                .map(c -> c.number.trim())
                .findFirst().orElse(null);
    }

    private static ArticleType parseType(String name) {
        if (name == null) return ArticleType.RAW_MATERIAL;
        try { return ArticleType.valueOf(name); }
        catch (IllegalArgumentException e) { return ArticleType.RAW_MATERIAL; }
    }

    /**
     * Rémunération du délégué sur ce reçu, selon le mode retenu par le
     * tenant. Le taux du délégué prime sur celui du tenant : sur le
     * terrain, deux délégués ne sont pas payés pareil.
     */

    /**
     * Montant réellement remis au producteur. Sans l'option de paiement
     * partiel, le montant dû est réputé payé : un reliquat ne peut pas
     * apparaître par simple oubli de saisie.
     */
    /**
     * Montant réellement remis au producteur, sur ce qui lui revient une
     * fois les retenues déduites. Sans l'option de paiement partiel, ce
     * solde est réputé versé : un reliquat ne peut pas apparaître par
     * simple oubli de saisie.
     */
    private static BigDecimal resolvePaid(TenantPreferences prefs, ProducerPurchaseUpsertDto p,
                                          BigDecimal payable) {
        if (!prefs.producerPartialPaymentEnabled() || p.amountPaid() == null) return payable;
        BigDecimal paid = p.amountPaid();
        if (paid.signum() < 0) {
            throw new BusinessException(Messages.msg("m.ppu-paid-negative"));
        }
        if (paid.compareTo(payable) > 0) {
            throw new BusinessException(Messages.msg("m.ppu-paid-exceeds-payable",
                    String.valueOf(paid), String.valueOf(payable)));
        }
        return paid;
    }


    // ─── Annulation (contre-passation) ─────────────────────────────

    /**
     * Contre-passe un reçu d'achat producteur.
     *
     * <p>Le reçu ne se modifie pas : il est déjà entré en stock, a fixé le
     * coût moyen et produit une écriture. On l'annule, et on ressaisit.
     * C'est aussi ce que l'aide en ligne promet depuis toujours.</p>
     *
     * <p>Trois refus plutôt qu'un forçage. Un reçu déjà réglé, une matière
     * déjà sortie du stock, une annulation déjà faite : dans les trois cas
     * l'annulation est refusée avec un motif lisible, au lieu de laisser
     * un stock négatif ou un règlement orphelin. Sur la seule voie
     * d'entrée matière d'une coopérative, un stock négatif silencieux
     * n'est pas défendable.</p>
     *
     * <p>Ordre : le statut d'abord, en écriture conditionnelle, pour que le
     * perdant d'une double annulation soit arrêté avant tout effet de
     * bord. Puis stock, avance, retenues, comptabilité.</p>
     */
    public ProducerPurchaseResponseDto cancel(UUID id, String reason) {
        ProducerPurchaseEntity e = loadOrFail(id);
        if (e.isCancelled()) {
            throw new BusinessException(Messages.msg("m.ppu-already-cancelled", e.ref));
        }

        List<ProducerPaymentEntity> payments = producerPayments.listForPurchase(id);
        if (!payments.isEmpty()) {
            throw new BusinessException(Messages.msg("m.ppu-cancel-settled", e.ref,
                    payments.get(0).ref));
        }

        BigDecimal weight = nz(e.weightKg);
        if (e.articleId != null && e.siteId != null && weight.signum() > 0) {
            BigDecimal available = stockItems.findByArticleAndSite(e.articleId, e.siteId)
                    .map(item -> item.quantity == null ? BigDecimal.ZERO : item.quantity)
                    .orElse(BigDecimal.ZERO);
            if (available.compareTo(weight) < 0) {
                throw new BusinessException(Messages.msg("m.ppu-cancel-stock-consumed",
                        e.ref, weight, available));
            }
        }

        if (!repo.tryCancel(id)) {
            throw new BusinessException(Messages.msg("m.ppu-already-cancelled", e.ref));
        }

        ProducerPurchaseCancellation c = new ProducerPurchaseCancellation();
        c.reason = reason == null ? "" : reason.trim();
        c.cancelledByEmail = actor();
        c.cancelledAt = Instant.now();

        // 1. Stock : sortie miroir, paire neutralisée, coût moyen recalculé.
        if (e.articleId != null && e.siteId != null && weight.signum() > 0) {
            StockMovementEntity original = stockMovements.listBySourceEntity(e.id).stream()
                    .filter(m -> m.kind == MovementKind.IN)
                    .findFirst()
                    .orElse(null);
            BigDecimal unitCost = nz(e.amount).divide(weight, 6, RoundingMode.HALF_UP);
            MovementInput compensation = new MovementInput(
                    e.articleId, e.siteId, MovementKind.OUT, weight, unitCost,
                    MovementSource.PRODUCER_PURCHASE, e.ref, e.id, null,
                    null, "Contre-passation " + e.ref + " : " + c.reason,
                    Instant.now(), false, null, false);
            if (original != null) {
                stockService.reverseEntry(original.id, compensation);
            } else {
                stockService.applyMovement(compensation);
            }
        }

        // 2. Avance du délégué : ce qui a réellement été imputé lui
        //    revient, borné comme à la prise (visuel expert du
        //    11/09/2026). Les reçus antérieurs au plafond n'ont pas de
        //    trace de plafond : pour eux, la totalité, comme avant.
        if (e.collectorAdvanceId != null) {
            BigDecimal imputed = e.marginImputed != null
                    ? nz(e.amountPaid).add(e.marginImputed)
                    : nz(e.amount).add(nz(e.delegateMargin));
            advances.creditBack(e.collectorAdvanceId, imputed);
            c.advanceCreditedBack = imputed;
        }

        // 3. Retenues sur crédits membres : le solde revient au membre et la
        //    ligne quitte le journal du crédit.
        BigDecimal restored = BigDecimal.ZERO;
        for (MemberCreditEntity credit : memberCredits.findImputedByPurchase(e.id)) {
            BigDecimal amount = credit.imputations == null ? BigDecimal.ZERO
                    : credit.imputations.stream()
                            .filter(i -> e.id.equals(i.purchaseId))
                            .map(i -> nz(i.amount))
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (amount.signum() > 0) {
                memberCredits.reverseImputation(credit.id, e.id, amount);
                restored = restored.add(amount);
            }
        }
        if (restored.signum() > 0) c.creditRestored = restored;

        // 4. Comptabilité : contre-passation idempotente, no-op si la pièce
        //    d'origine était partie en quarantaine. Les deux pièces du
        //    reçu (achat, puis solde du fournisseur) se contre-passent
        //    chacune.
        accounting.reverseFrom(PostingSourceType.PRODUCER_PURCHASE, e.id, c.reason)
                .ifPresent(piece -> c.reversalPieceRef = piece.ref);
        accounting.reverseFrom(
                PostingSourceType.PRODUCER_PURCHASE_SETTLEMENT, e.id, c.reason);

        e.status = ProducerPurchaseStatus.CANCELLED;
        e.cancellation = c;
        e.updatedAt = Instant.now();
        repo.replace(e);

        audit.event(AuditEventType.PRODUCER_PURCHASE_CANCELLED)
                .actorEmail(actor())
                .target("producer_purchase", e.id.toString(), e.ref)
                .tenant(tenantContext.tenantId(), null)
                .description("Contre-passation de " + e.ref + " : " + c.reason)
                .record();
        return ProducerPurchaseResponseDto.from(e);
    }

    /**
     * Rattache un reçu à une campagne, après coup.
     *
     * <p>Un reçu dont le libellé de campagne n'a pas été reconnu à
     * l'import est créé sans rattachement : il écrit bien le stock et la
     * dette, mais sort de tous les états filtrés par campagne, production
     * et rendement compris. On le découvre en constatant un tonnage qui
     * ne tombe pas juste, et il n'existait aucun geste pour le réparer :
     * l'annulation aurait défait des écritures, et la réimportation
     * recréé un doublon (15/09/2026).</p>
     *
     * <p>La campagne est une donnée de classement : la poser ne touche ni
     * au stock, ni à la dette, ni aux écritures. C'est ce qui rend ce
     * rattrapage sûr, là où corriger un poids ne le serait pas.</p>
     */
    public ProducerPurchaseResponseDto attachCampaign(UUID id, UUID campaignId) {
        ProducerPurchaseEntity e = loadOrFail(id);
        if (e.campaignId != null) {
            throw new BusinessException(Messages.msg("m.ppu-campaign-already-set", e.ref));
        }
        CampaignEntity campaign = campaignResolver.resolve(campaignId);
        if (!repo.setCampaign(id, campaign.id)) {
            throw new BusinessException(Messages.msg("m.ppu-campaign-already-set", e.ref));
        }
        audit.event(AuditEventType.PRODUCER_PURCHASE_CREATED)
                .actorEmail(actor())
                .target("producer_purchase", id.toString(), e.ref)
                .tenant(tenantContext.tenantId(), null)
                .description("Reçu " + e.ref + " rattaché à la campagne " + campaign.label)
                .record();
        return ProducerPurchaseResponseDto.from(loadOrFail(id));
    }

    /**
     * Pose le nombre de sacs d'un reçu saisi sans lui.
     *
     * <p>Le nombre de sacs est devenu obligatoire le 16/11/2026, et les
     * reçus d'avant n'en ont pas toujours : sans lui, un chargement ne
     * sait pas combien de sacs d'origine il emporte. Comme la campagne,
     * c'est une donnée de lecture : la poser ne touche ni au poids, ni
     * au stock, ni aux écritures. Un nombre déjà posé ne se réécrit pas
     * ici.</p>
     */
    public ProducerPurchaseResponseDto setBags(UUID id, int nbSacs) {
        ProducerPurchaseEntity e = loadOrFail(id);
        if (e.isCancelled()) {
            throw new BusinessException(Messages.msg("m.ppu-already-cancelled", e.ref));
        }
        if (e.nbSacs != null || !repo.setBags(id, nbSacs)) {
            throw new BusinessException(Messages.msg("m.ppu-bags-already-set", e.ref));
        }
        audit.event(AuditEventType.PRODUCER_PURCHASE_CREATED)
                .actorEmail(actor())
                .target("producer_purchase", id.toString(), e.ref)
                .tenant(tenantContext.tenantId(), null)
                .description("Reçu " + e.ref + " : " + nbSacs + " sacs posés")
                .record();
        return ProducerPurchaseResponseDto.from(loadOrFail(id));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private ProducerPurchaseEntity loadOrFail(UUID id) {
        return repo.findById(id).orElseThrow(
                () -> new NotFoundException(Messages.msg("m.ppu-receipt-not-found", id)));
    }

    private String actor() { try { return jwt.getName(); } catch (Exception e) { return null; } }
    private UUID safeUserId() { try { return tenantContext.userId(); } catch (Exception e) { return null; } }
}
