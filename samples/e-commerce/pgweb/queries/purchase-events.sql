-- pgweb: host="postgres" title="Events of one purchase" mode="readonly"
-- Shows the events of the latest order's purchase: its cart, order, payments and shipment, in the order they were stored.
-- To see another purchase, put the end of its order id, after the last ':', in place of the select in the line that starts with 'with'.
-- The order page shows the order id, for example: with picked(tail) as (values ('<customer id>-1'))
with picked(tail) as (select split_part(order_id_value, ':', 4) from order_status order by placed_at desc limit 1)
select stream_id, stream_position, global_position, message_type, message_id,
       message_metadata->>'correlationId' as correlation_id,
       message_metadata->>'causationId' as causation_id,
       message_data, message_metadata, created
from messages, picked
where stream_id in ('ShoppingCart-' || tail, 'Order-' || tail, 'Payment-' || tail, 'Shipment-' || tail)
   or stream_id like 'Payment-' || tail || '-%'
order by global_position;
