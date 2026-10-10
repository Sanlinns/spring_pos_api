package com.binhlaig.pos.receipt.dto;

import lombok.*;
import java.math.BigDecimal;


@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReceiptResponse {
    private Long id;
    private String receiptNo;
    private String status;
    private BigDecimal grandTotal;
    private String createdAt;
}