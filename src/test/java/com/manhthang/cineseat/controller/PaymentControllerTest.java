package com.manhthang.cineseat.controller;

import com.manhthang.cineseat.dto.response.VnpayIpnResponse;
import com.manhthang.cineseat.service.impl.VnpayIpnHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class PaymentControllerTest {

    private MockMvc mockMvc;

    @Mock
    private VnpayIpnHandler vnpayIpnHandler;

    @InjectMocks
    private PaymentController paymentController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(paymentController).build();
    }

    @Test
    void vnpayIpn_PassesQueryParamsAndReturnsVnpayJsonShape() throws Exception {
        when(vnpayIpnHandler.handle(Map.of("vnp_TxnRef", "5T1", "vnp_Amount", "9000000")))
                .thenReturn(VnpayIpnResponse.confirmed());

        mockMvc.perform(get("/api/payments/vnpay/ipn")
                        .param("vnp_TxnRef", "5T1")
                        .param("vnp_Amount", "9000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("00"))
                .andExpect(jsonPath("$.Message").value("Confirm Success"));
    }

    @Test
    void vnpayIpn_RejectedResultIsStillHttp200() throws Exception {
        when(vnpayIpnHandler.handle(Map.of())).thenReturn(VnpayIpnResponse.invalidSignature());

        mockMvc.perform(get("/api/payments/vnpay/ipn"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("97"));
    }
}
