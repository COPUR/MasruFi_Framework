package com.masrufi.framework.application.service;

import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryQardHassanLoanRepository {

    private InMemoryQardHassanLoanRepository() {
    }

    public static QardHassanLoanRepository create() {
        Map<String, QardHassanLoan> store = new ConcurrentHashMap<>();
        return (QardHassanLoanRepository) Proxy.newProxyInstance(
                QardHassanLoanRepository.class.getClassLoader(),
                new Class<?>[]{QardHassanLoanRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        QardHassanLoan loan = (QardHassanLoan) args[0];
                        store.put(loan.getId(), loan);
                        yield loan;
                    }
                    case "findById" -> Optional.ofNullable(store.get((String) args[0]));
                    case "findByBorrowerId" -> {
                        String borrowerId = (String) args[0];
                        yield store.values().stream()
                                .filter(loan -> borrowerId.equals(loan.getBorrowerId()))
                                .toList();
                    }
                    case "findByLenderId" -> {
                        String lenderId = (String) args[0];
                        yield store.values().stream()
                                .filter(loan -> lenderId.equals(loan.getLenderId()))
                                .toList();
                    }
                    case "findAll" -> List.copyOf(store.values());
                    case "deleteAll" -> {
                        store.clear();
                        yield null;
                    }
                    case "toString" -> "InMemoryQardHassanLoanRepository";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException("Unsupported repository method: " + method.getName());
                }
        );
    }
}
