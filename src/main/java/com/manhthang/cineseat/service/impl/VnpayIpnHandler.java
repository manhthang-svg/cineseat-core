package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.VnpayIpnResponse;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.enums.VnpayPaymentOutcome;
import com.manhthang.cineseat.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class VnpayIpnHandler {

    private final VnpayGateway vnpayGateway;
    private final PaymentRepository paymentRepository;
    private final VnpayPaymentWriter vnpayPaymentWriter;
    private final Clock clock;

    public VnpayIpnResponse handle(Map<String, String> params) {
        if (!vnpayGateway.isValidSignature(params)) {
            return VnpayIpnResponse.invalidSignature();
        }
        try {
            Optional<Payment> found = paymentRepository.findByTxnRefAndDeletedFalse(params.get("vnp_TxnRef"));
            if (found.isEmpty()) {
                return VnpayIpnResponse.orderNotFound();
            }
            Payment payment = found.get();

            String expectedAmount = VnpayGateway.toVnpayAmount(payment.getAmount());
            if (!expectedAmount.equals(params.get("vnp_Amount"))) {
                return VnpayIpnResponse.invalidAmount();
            }

            if (payment.getStatus() != PaymentStatus.PENDING) {
                return VnpayIpnResponse.alreadyConfirmed();
            }

            boolean paid = "00".equals(params.get("vnp_ResponseCode"))
                    && "00".equals(params.get("vnp_TransactionStatus"));
            return applyResult(payment, paid, params);
        } catch (RuntimeException e) {
            log.error("VNPay IPN failed for txnRef {}", params.get("vnp_TxnRef"), e);
            return VnpayIpnResponse.unknownError();
        }
    }

    private VnpayIpnResponse applyResult(Payment payment, boolean paid, Map<String, String> params) {
        String responseCode = params.get("vnp_ResponseCode");
        VnpayPaymentOutcome outcome = paid
                ? vnpayPaymentWriter.confirm(payment.getId(), payment.getBooking().getId(),
                        params.get("vnp_TransactionNo"), responseCode, clock.instant())
                : vnpayPaymentWriter.fail(payment.getId(), responseCode);

        return switch (outcome) {
            case CONFIRMED, FAILED -> VnpayIpnResponse.confirmed();
            case REFUND_REQUIRED -> {
                log.warn("Payment {} (txnRef {}) succeeded but its booking is no longer pending: refund required",
                        payment.getId(), payment.getTxnRef());
                yield VnpayIpnResponse.confirmed();
            }
            case ALREADY_PROCESSED -> VnpayIpnResponse.alreadyConfirmed();
        };
    }
}
