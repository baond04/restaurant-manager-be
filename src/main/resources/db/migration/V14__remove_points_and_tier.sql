-- Bỏ hoàn toàn điểm thưởng và hạng khách hàng khỏi CSDL.
drop table if exists point_ledger;
alter table users drop column if exists points;
alter table bills
    drop column if exists points_amount,
    drop column if exists points_used,
    drop column if exists points_earned;

