-- Tín hiệu huấn luyện mô hình gợi ý: ngoài lượt gọi món đã thanh toán, đánh giá tốt (từ 4 sao, không bị ẩn) cộng thêm 1.
-- Đánh giá thấp không cộng: món khách đã ăn rồi chê vẫn giữ lượt gọi, nhưng không được tăng thêm.
create or replace view v_interactions as
select customer_id, item_id, sum(w) as weight, max(ts) as ts
from (select o.customer_id, oi.item_id, oi.qty as w, o.closed_at as ts
      from order_items oi
               join orders o on o.id = oi.order_id
      where o.status = 'COMPLETED' and o.customer_id is not null and oi.status = 'ORDERED'
      union all
      select customer_id, item_id, 1, created_at
      from reviews
      where rating >= 4 and not hidden) x
group by customer_id, item_id;
