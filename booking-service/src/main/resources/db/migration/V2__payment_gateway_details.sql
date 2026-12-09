-- =============================================================================
--  V2: thông tin cổng trả về cho giao dịch (dùng cho VNPay).
--
--  Với VNPay, payments.transaction_no giữ vnp_TxnRef (mã do hệ thống tự sinh
--  lúc tạo giao dịch PENDING, cũng là khoá chống ghi trùng). Mã giao dịch phía
--  VNPay (vnp_TransactionNo) và thời điểm trả tiền (vnp_PayDate) chỉ có khi
--  IPN gọi về, nên lưu ở hai cột riêng dưới đây. Stripe không dùng hai cột này.
-- =============================================================================
ALTER TABLE payments ADD COLUMN IF NOT EXISTS gateway_transaction_no VARCHAR(100);
ALTER TABLE payments ADD COLUMN IF NOT EXISTS paid_at                TIMESTAMP(6);
