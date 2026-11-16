package com.ntech.cabosse.producerpurchase.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Le nombre de sacs posé sur un reçu saisi sans lui (16/11/2026). */
public record SetReceiptBagsDto(
        @NotNull(message = "{v.sacs-requis}")
        @Min(value = 1, message = "{v.sacs-requis}")
        Integer nbSacs
) {}
