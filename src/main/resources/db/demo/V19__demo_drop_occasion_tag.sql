-- Bỏ thẻ "Tiệc": không chỗ nào lọc theo thẻ này; dịp (sinh nhật, liên hoan) trợ lý hiểu từ câu chat. item_tags xóa theo (on delete cascade).
delete from tags where name = 'Tiệc' and type = 'OCCASION';
