package com.manhthang.cineseat.controller;

import com.manhthang.cineseat.dto.response.VnpayIpnResponse;
import com.manhthang.cineseat.service.impl.VnpayIpnHandler;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Tag(name = "Payments", description = "Server-to-server callbacks from payment providers")
public class PaymentController {

    private final VnpayIpnHandler vnpayIpnHandler;

    @GetMapping("/vnpay/ipn")
    @Operation(summary = "VNPay IPN: always HTTP 200 with RspCode")
    public VnpayIpnResponse vnpayIpn(@RequestParam Map<String, String> params) {
        return vnpayIpnHandler.handle(params);
    }
}
