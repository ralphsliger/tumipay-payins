package com.tumipay.api.response;

public record PayInDetailResponse(
    PayInResponse order,
    PageResponse<TransferResponse> transfers,
    PageResponse<StateHistoryResponse> stateHistory) {}
