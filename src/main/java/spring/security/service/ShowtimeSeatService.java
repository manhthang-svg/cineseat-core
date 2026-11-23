package spring.security.service;

import spring.security.dto.request.HoldSeatRequest;
import spring.security.dto.response.HoldSeatResponse;

public interface ShowtimeSeatService {
    HoldSeatResponse holdSeats(HoldSeatRequest request);
}
