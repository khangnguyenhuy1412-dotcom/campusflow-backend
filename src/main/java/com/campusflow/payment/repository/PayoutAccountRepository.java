package com.campusflow.payment.repository;

import com.campusflow.payment.entity.PayoutAccount;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayoutAccountRepository extends JpaRepository<PayoutAccount, Long> {
}
