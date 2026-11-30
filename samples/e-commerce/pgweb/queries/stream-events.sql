-- pgweb: host="postgres" title="Events of one stream, with their metadata" mode="readonly"
-- Shows the stream of the latest event. To see another stream, put its id in place of the subquery,
-- for example: where stream_id = 'Order-...'
select stream_id, stream_position, global_position, message_type, message_id,
       message_metadata->>'correlationId' as correlation_id,
       message_metadata->>'causationId' as causation_id,
       message_data, message_metadata, created
from messages
where stream_id = (select stream_id from messages order by global_position desc limit 1)
order by stream_position;
