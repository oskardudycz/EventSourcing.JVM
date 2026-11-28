package io.eventdriven.ecommerce.payments;

import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.testing.api.ApiE2ESpecification.TestRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;

public final class PaymentRequests {
    private PaymentRequests() {}

    public static final String sandboxPayments = "/sandbox/payments";

    public static String checkoutPageOf(Payment.Id paymentId) {
        return "/sandbox/checkout/" + paymentId.tail();
    }

    public static TestRequest sandboxCheckoutPage(String sessionId) {
        return request -> request.get().uri("/sandbox/checkout/{sessionId}", sessionId);
    }

    public static TestRequest payOnTheCheckoutPage(Payment.Id paymentId, String cardNumber) {
        return request -> request.post()
                .uri(checkoutPageOf(paymentId))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("cardNumber=" + URLEncoder.encode(cardNumber, StandardCharsets.UTF_8));
    }

    public static TestRequest sandboxPaymentsPage() {
        return request -> request.get().uri(sandboxPayments);
    }

    public static TestRequest providerIsUnreachableFor(Payment.Id paymentId) {
        return switchPaymentFault(paymentId, SandboxPaymentGateway.Fault.Unreachable, true);
    }

    public static TestRequest providerRefusesEverythingAfterAuthorizing(Payment.Id paymentId) {
        return switchPaymentFault(paymentId, SandboxPaymentGateway.Fault.RefuseEverythingAfterAuthorizing, true);
    }

    public static TestRequest providerRefusesTheFirstCaptureOf(Payment.Id paymentId) {
        return switchPaymentFault(paymentId, SandboxPaymentGateway.Fault.RefuseTheFirstCapture, true);
    }

    public static TestRequest switchPaymentFault(Payment.Id paymentId, SandboxPaymentGateway.Fault fault, boolean on) {
        return request -> request.post()
                .uri(sandboxPayments + "/{paymentTail}/faults/{fault}", paymentId.tail(), fault)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("on=" + on);
    }
}
