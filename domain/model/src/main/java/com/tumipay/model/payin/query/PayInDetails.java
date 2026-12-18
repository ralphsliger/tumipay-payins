package com.tumipay.model.payin.query;

import com.tumipay.model.payin.PayInSnapshot;

public record PayInDetails(PayInSnapshot order, TransferPage transfers, HistoryPage stateHistory) {}
