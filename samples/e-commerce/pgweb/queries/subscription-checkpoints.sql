-- pgweb: host="postgres" title="Subscription checkpoints" mode="readonly"
-- Each store subscription's last processed position, next to the last position in the event store.
select processor_id as subscription,
       last_processed_position,
       (select max(global_position) from messages) as last_position_in_store
from processor_checkpoints
order by processor_id;
