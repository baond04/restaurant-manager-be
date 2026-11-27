-- Gộp khu vực Tầng 1 (Sảnh A + Quầy bar -> Tầng 1) và Tầng 2 (Sảnh B + Sân thượng -> Tầng 2), giữ nguyên 3 phòng VIP ở Tầng 3.
-- Đổi tên mã bàn Tầng 1 thành A1..A14 và Tầng 2 thành B1..B14.

update areas set name = 'Tầng 1', type = 'HALL', plan_w = 806, plan_h = 430 where id = 1;
update areas set name = 'Tầng 2', type = 'HALL', plan_w = 806, plan_h = 430 where id = 3;

update dining_tables set area_id = 1 where area_id = 2;
update dining_tables set area_id = 3 where area_id = 4;
update reservations set area_id = 1 where area_id = 2;
update reservations set area_id = 3 where area_id = 4;
update schedules set area_id = 1 where area_id = 2;
update schedules set area_id = 3 where area_id = 4;

delete from areas where id in (2, 4);

update dining_tables set code = 'A1' where code = 'A01';
update dining_tables set code = 'A2' where code = 'A02';
update dining_tables set code = 'A3' where code = 'A03';
update dining_tables set code = 'A4' where code = 'A04';
update dining_tables set code = 'A5' where code = 'A05';
update dining_tables set code = 'A6' where code = 'A06';
update dining_tables set code = 'A7' where code = 'A07';
update dining_tables set code = 'A8' where code = 'A08';
update dining_tables set code = 'A9' where code = 'A09';
update dining_tables set code = 'A11' where code = 'BR01';
update dining_tables set code = 'A12' where code = 'BR02';
update dining_tables set code = 'A13' where code = 'BR03';
update dining_tables set code = 'A14' where code = 'BR04';

update dining_tables set code = 'B1' where code = 'B01';
update dining_tables set code = 'B2' where code = 'B02';
update dining_tables set code = 'B3' where code = 'B03';
update dining_tables set code = 'B4' where code = 'B04';
update dining_tables set code = 'B5' where code = 'B05';
update dining_tables set code = 'B6' where code = 'B06';
update dining_tables set code = 'B7' where code = 'B07';
update dining_tables set code = 'B8' where code = 'B08';
update dining_tables set code = 'B9' where code = 'T01';
update dining_tables set code = 'B10' where code = 'T02';
update dining_tables set code = 'B11' where code = 'T03';
update dining_tables set code = 'B12' where code = 'T04';
update dining_tables set code = 'B13' where code = 'T05';
update dining_tables set code = 'B14' where code = 'T06';

