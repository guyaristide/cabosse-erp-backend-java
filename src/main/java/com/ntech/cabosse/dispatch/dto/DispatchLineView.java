package com.ntech.cabosse.dispatch.dto;

import com.ntech.cabosse.dispatch.entity.DispatchLine;

import java.math.BigDecimal;
import java.util.UUID;

/** Une ligne du bordereau, telle qu'elle a été écrite (CE-195). */
public record DispatchLineView(
        UUID receiptId,
        /** Le stock de départ appelé, quand la ligne vient de là : une correction en repart. */
        UUID openingMovementId,
        String receiptRef,
        String lotRef,
        BigDecimal grossKg,
        Integer bagsCount,
        BigDecimal netKg,
        BigDecimal cmupAtDispatch,
        String comment,
        /** Sacs d'origine sortis de la source, au prorata du poids. */
        BigDecimal originBags,
        /** Part de la ligne dans les sacs à charger. */
        BigDecimal loadBags
) {
    public static DispatchLineView from(DispatchLine l) {
        return new DispatchLineView(l.receiptId, l.openingMovementId, l.receiptRef, l.lotRef,
                l.grossKg, l.bagsCount, l.netKg, l.cmupAtDispatch, l.comment,
                l.originBags, l.loadBags);
    }
}
