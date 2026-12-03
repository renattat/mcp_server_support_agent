package com.renat.mspserversupportagent.tool;

import com.renat.mspserversupportagent.domain.Customer;
import com.renat.mspserversupportagent.domain.CustomerOrder;
import com.renat.mspserversupportagent.domain.Payment;
import com.renat.mspserversupportagent.domain.Product;
import com.renat.mspserversupportagent.dto.SupportDtos;
import com.renat.mspserversupportagent.repository.*;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * Read-only MCP tools: everything the agent uses to <em>understand</em> an email
 * before it acts — identify the customer, pull orders and products, detect a
 * duplicate charge, check a warranty window, and review past tickets for repeat
 * failures. No method here mutates state.
 */
@Service
@Transactional(readOnly = true)
public class SupportQueryTools {

    private final CustomerRepository customers;
    private final ProductRepository products;
    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final SupportTicketRepository tickets;

    public SupportQueryTools(CustomerRepository customers, ProductRepository products, OrderRepository orders, PaymentRepository payments, SupportTicketRepository tickets) {
        this.customers = customers;
        this.products = products;
        this.orders = orders;
        this.payments = payments;
        this.tickets = tickets;
    }

    // Identity the customer
    @McpTool(name = "lookup_customer_by_email",
            description = "Look up a customer account by their email address. Returns name, contact details, preffered language, and loyalty tier." +
                    "Use this first to identify who sent email and how to address them.")
    SupportDtos.CustomerInfo lookupCustomerByEmail(
            @McpToolParam(description = "the customer's email address, e.g. sarah.mitchell@example.com")
            String email) {
        Customer customer = customers.findByEmailIgnoreCase(email.trim())
                .orElseThrow(() -> new IllegalArgumentException("No customer account found for email: " + email));
        return toCustomerInfo(customer);
    }


    // Pull the customer's orders
    @McpTool(name = "get_customers_orders", description = "List all orders placed by a customer (most recent first), " +
            " each with its line items and payments. Use this to find the order an email is about, " +
            " or to see the customer's purchase history.")
    public List<SupportDtos.OrderDetails> getCustomerOrders(@McpToolParam(description = "The customer's email address") String email) {
        return orders.findByCustomerEmailIgnoreCaseOrderByOrderDateDesc(email.trim())
                .stream()
                .map(this::toOrderDetails)
                .toList();
    }

    @McpTool(name = "get_order_by_number", description = "Fetch a single order by its order number (the reference customers quote, e.g. \"#4471\", including line items " +
            " and every payments charged against it")
    private SupportDtos.CustomerInfo toCustomerInfo(Customer c) {
        return new SupportDtos.CustomerInfo(c.getId(), c.getFullName(), c.getEmail(), c.getPhone(),
                c.getPreferredLanguage(), c.getLoyaltyTier().name());
    }

    @McpTool(name = "lookup_product_by_name_or_sku",
            description = "Search for products by name or SKU. Returns product details including price, specifications, and warranty period. " +
                    "Use this when customers ask about product features, availability, or warranty.")
    public List<SupportDtos.ProductInfo> lookupProductByNameOrSku(
            @McpToolParam(description = "Product name or SKU to search for, e.g., 'ZenFlow Yoga Mat' or 'YOGA-08'")
            String query) {

        List<Product> prods = products.findByNameContainingIgnoreCaseOrSkuContainingIgnoreCase(query.trim(), query.trim());

        return prods.stream()
                .map(this::toProductInfo)
                .toList();
    }

    @McpTool(name = "check_warranty_status",
            description = "Check if a product is still under warranty based on the order date and warranty period. " +
                    "Returns warranty end date and whether the product is currently covered.")
    public SupportDtos.WarrantyStatus checkWarrantyStatus(
            @McpToolParam(description = "The order number, e.g., '4471'")
            String orderNumber,
            @McpToolParam(description = "The product SKU, e.g., 'YOGA-08'")
            String sku) {

        CustomerOrder order = orders.findByOrderNumber(orderNumber.trim())
                .orElseThrow(() -> new IllegalArgumentException("No order found with number: " + orderNumber));

        Product product = products.findBySkuIgnoreCase(sku.trim())
                .orElseThrow(() -> new IllegalArgumentException("No product found with SKU: " + sku));

        LocalDate warrantyEndDate = order.getOrderDate().plusMonths(product.getWarrantyMonths());
        boolean inWarranty = LocalDate.now().isBefore(warrantyEndDate);

        String summary = String.format("Product '%s' (SKU: %s) from order %s has %d months warranty. " +
                        "Warranty end date: %s. Currently %s warranty.",
                product.getName(), sku, orderNumber, product.getWarrantyMonths(),
                warrantyEndDate, inWarranty ? "IN" : "OUT OF");

        return new SupportDtos.WarrantyStatus(
                orderNumber, sku, product.getName(),
                order.getOrderDate(), product.getWarrantyMonths(),
                warrantyEndDate, inWarranty, summary);
    }

    private SupportDtos.ProductInfo toProductInfo(Product p) {
        return new SupportDtos.ProductInfo(
                p.getId(), p.getSku(), p.getName(), p.getDescription(),
                p.getCategory(), p.getPrice(), p.getCurrency(),
                p.getSpecifications(), p.getWarrantyMonths(), p.getStockQuantity());
    }

    private SupportDtos.OrderDetails toOrderDetails(CustomerOrder order) {
        List<SupportDtos.OrderItemInfo> items = order.getItems().stream()
                .map(i -> new SupportDtos.OrderItemInfo(i.getProduct().getSku(), i.getProduct().getName(),
                        i.getQuantity(), i.getUnitPrice()))
                .toList();
        List<SupportDtos.PaymentInfo> payments = order.getPayments().stream().map(this::toPaymentInfo).toList();
        Customer customer = order.getCustomer();
        return new SupportDtos.OrderDetails(order.getOrderNumber(), customer.getFullName(), customer.getEmail(), order.getOrderDate(),
                order.getStatus().name(), order.getShippingAddress(), order.getTotalAmount(), order.getCurrency(),
                items, payments);
    }

    private SupportDtos.PaymentInfo toPaymentInfo(Payment payment) {
        return new SupportDtos.PaymentInfo(payment.getId(), payment.getAmount(), payment.getCurrency(), payment.getPaymentMethod(),
                payment.getTransactionRef(), payment.getStatus().name(), payment.getChargedAt());
    }


}
