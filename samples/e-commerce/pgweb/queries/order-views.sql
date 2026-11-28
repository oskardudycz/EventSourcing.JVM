-- pgweb: host="postgres" title="Views of one order" mode="readonly"
-- Shows the views of the latest order. To see another order, put its id in place of the select in the first line,
-- for example: with picked(order_id_value) as (values ('urn:ecommerce:order:...'))
with picked(order_id_value) as (select order_id_value from order_status order by placed_at desc limit 1)
select 'order_status' as view, to_jsonb(v) as document from order_status v join picked using (order_id_value)
union all
select 'customer_order', to_jsonb(v) from customer_order v join picked using (order_id_value)
union all
select 'pending_order', to_jsonb(v) from pending_order v join picked using (order_id_value)
union all
select 'order_awaiting_payment', to_jsonb(v) from order_awaiting_payment v join picked using (order_id_value);
