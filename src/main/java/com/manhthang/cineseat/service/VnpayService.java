package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.response.VnpayPaymentUrlResponse;

public interface VnpayService {

    VnpayPaymentUrlResponse createPaymentUrl(Long bookingId, String clientIp);
}
