package io.eventdriven.ecommerce;

import io.eventdriven.core.messaging.MessageContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.web.filter.OncePerRequestFilter;

public class CustomerOfTheRequest extends OncePerRequestFilter {
    private static final Pattern customerPath = Pattern.compile("^(?:/shop)?/customers/([^/]+)");

    private final MessageContext messageContext;

    public CustomerOfTheRequest(MessageContext messageContext) {
        this.messageContext = messageContext;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var customer = customerPath.matcher(request.getRequestURI());

        if (!customer.find()) {
            chain.doFilter(request, response);
            return;
        }

        try (var _ = messageContext.forCustomer(customer.group(1))) {
            chain.doFilter(request, response);
        }
    }
}
