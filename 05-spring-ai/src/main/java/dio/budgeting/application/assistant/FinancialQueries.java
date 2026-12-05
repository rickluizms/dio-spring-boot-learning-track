package dio.budgeting.application.assistant;

import dio.budgeting.application.output.TransactionOutput;
import dio.budgeting.domain.Category;
import dio.budgeting.domain.Transaction;
import dio.budgeting.domain.TransactionRepository;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.*;
import static dio.budgeting.application.assistant.AssistantModels.*;

@Service
public class FinancialQueries {
    private final TransactionRepository repository;
    public FinancialQueries(TransactionRepository repository) { this.repository = repository; }

    public List<TransactionOutput> list(Category category) {
        return transactions(category).stream().map(TransactionOutput::from).toList();
    }
    public Totals totals(Category category) {
        var transactions = transactions(category);
        Map<Category, BigDecimal> byCategory = new EnumMap<>(Category.class);
        for (var c : Category.values()) byCategory.put(c, new BigDecimal("0.00"));
        BigDecimal total = new BigDecimal("0.00");
        for (var transaction : transactions) {
            var value = BigDecimal.valueOf(transaction.getAmount(), 2);
            byCategory.merge(transaction.getCategory(), value, BigDecimal::add);
            total = total.add(value);
        }
        return new Totals(transactions.size(), total, byCategory);
    }
    private List<Transaction> transactions(Category category) {
        return category == null ? repository.findAll() : repository.findAllByCategory(category);
    }
}
