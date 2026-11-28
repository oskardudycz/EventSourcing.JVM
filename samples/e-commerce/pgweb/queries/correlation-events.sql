-- pgweb: host="postgres" title="Events of one correlation id" mode="readonly"
-- Shows the events of the latest event's correlation id. To follow another one, put it in place of the subquery,
-- for example: where message_metadata->>'correlationId' = '...'
select global_position, stream_id, message_type,
       message_metadata->>'correlationId' as correlation_id,
       message_metadata->>'causationId' as causation_id,
       message_id, created
from messages
where message_metadata->>'correlationId' =
      (select message_metadata->>'correlationId' from messages order by global_position desc limit 1)
order by global_position;
