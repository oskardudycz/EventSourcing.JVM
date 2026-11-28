package io.eventdriven.ecommerce.payments.sandbox;

import io.eventdriven.core.identifiers.Urns;
import io.eventdriven.ecommerce.payments.Payment;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

@Controller
@RequestMapping("/sandbox/payments")
public class SandboxPaymentsPage {
    public record FaultSwitch(SandboxPaymentGateway.Fault fault, boolean on) {}

    public record PaymentRow(String paymentTail, List<String> calls, List<FaultSwitch> faults) {}

    private final SandboxPaymentGateway gateway;

    public SandboxPaymentsPage(SandboxPaymentGateway gateway) {
        this.gateway = gateway;
    }

    @GetMapping
    public String show(Model model) {
        model.addAttribute(
                "payments",
                gateway.payments().stream().map(SandboxPaymentsPage::rowOf).toList());
        return "sandbox/payments";
    }

    @PostMapping("/{paymentTail}/faults/{fault}")
    public RedirectView switchFault(
            @PathVariable String paymentTail,
            @PathVariable SandboxPaymentGateway.Fault fault,
            @RequestParam boolean on) {
        var paymentId = new Payment.Id(Urns.of("ecommerce", "payment", paymentTail));

        if (on) gateway.switchOn(paymentId, fault);
        else gateway.switchOff(paymentId, fault);

        var redirect = new RedirectView("/sandbox/payments", true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        return redirect;
    }

    private static PaymentRow rowOf(SandboxPaymentGateway.PaymentCalls payment) {
        return new PaymentRow(
                payment.paymentId().tail(),
                payment.calls(),
                Arrays.stream(SandboxPaymentGateway.Fault.values())
                        .map(fault -> new FaultSwitch(fault, payment.faults().contains(fault)))
                        .toList());
    }
}
