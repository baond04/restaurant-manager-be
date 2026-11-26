-- Khách quét VietQR trả tiền tại bàn rồi bấm "Đã chuyển khoản": tạo yêu cầu TRANSFERRED để thu ngân kiểm tra app ngân hàng và xác nhận.
alter table service_requests drop constraint if exists service_requests_type_check;
alter table service_requests add constraint service_requests_type_check
    check (type in ('CALL_STAFF', 'REQUEST_BILL', 'EXTRA_WATER', 'EXTRA_UTENSIL', 'OPEN_TABLE', 'OTHER', 'TRANSFERRED'));
