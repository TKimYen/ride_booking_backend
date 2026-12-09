package com.ridebooking.payment.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/** Câu trả lời IPN theo đúng định dạng VNPay: {@code {"RspCode":"00","Message":"..."}}. */
public record VnpayIpnResponse(String rspCode, String message) {

    public static final VnpayIpnResponse CONFIRM_SUCCESS = new VnpayIpnResponse("00", "Confirm Success");
    public static final VnpayIpnResponse ORDER_NOT_FOUND = new VnpayIpnResponse("01", "Order not found");
    public static final VnpayIpnResponse ALREADY_CONFIRMED = new VnpayIpnResponse("02", "Order already confirmed");
    public static final VnpayIpnResponse INVALID_AMOUNT = new VnpayIpnResponse("04", "Invalid amount");
    public static final VnpayIpnResponse INVALID_CHECKSUM = new VnpayIpnResponse("97", "Invalid Checksum");
    public static final VnpayIpnResponse UNKNOWN_ERROR = new VnpayIpnResponse("99", "Unknown error");

    /** Body JSON với đúng tên khoá viết hoa VNPay yêu cầu. */
    public Map<String, String> toBody() {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("RspCode", rspCode);
        body.put("Message", message);
        return body;
    }
}
