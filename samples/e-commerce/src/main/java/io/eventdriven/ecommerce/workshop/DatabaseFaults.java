package io.eventdriven.ecommerce.workshop;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;

public class DatabaseFaults {
    public enum Fault {
        CommitOfTheCapturedPaymentInTheOrderStatusFailsOnce
    }

    private final JdbcTemplate jdbc;
    private final Map<String, Set<Fault>> switchedOn = new ConcurrentHashMap<>();

    public DatabaseFaults(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void switchOnForCustomer(String customerId, Fault fault) {
        var customer = UUID.fromString(customerId);
        var name = namedFor(customer);

        jdbc.execute("""
                create or replace function serialization_fails_once() returns trigger language plpgsql as $$
                begin
                  if nextval(tg_argv[0]::regclass) = 1 then
                    raise exception 'could not serialize access due to read/write dependencies among transactions'
                      using errcode = 'serialization_failure';
                  end if;
                  return null;
                end $$""");
        jdbc.execute("drop trigger if exists %s on order_status".formatted(name));
        jdbc.execute("drop sequence if exists %s".formatted(name));
        jdbc.execute("create sequence %s".formatted(name));
        jdbc.execute("""
                create constraint trigger %1$s after update on order_status
                deferrable initially deferred for each row
                when (new.customer_id = '%2$s' and new.payment = 'Captured' and old.payment <> 'Captured')
                execute function serialization_fails_once('%1$s')""".formatted(name, customer));
        switchedOn
                .computeIfAbsent(customerId, _ -> ConcurrentHashMap.newKeySet())
                .add(fault);
    }

    public void switchOffForCustomer(String customerId, Fault fault) {
        var name = namedFor(UUID.fromString(customerId));

        jdbc.execute("drop trigger if exists %s on order_status".formatted(name));
        jdbc.execute("drop sequence if exists %s".formatted(name));
        var faults = switchedOn.get(customerId);
        if (faults != null) faults.remove(fault);
    }

    public boolean isOnForCustomer(String customerId, Fault fault) {
        var faults = switchedOn.get(customerId);
        return faults != null && faults.contains(fault);
    }

    private static String namedFor(UUID customer) {
        return "serialization_fails_once_" + customer.toString().replace('-', '_');
    }
}
