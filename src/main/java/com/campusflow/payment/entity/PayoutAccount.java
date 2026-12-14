package com.campusflow.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The bank account where a user receives money: refunds as a buyer, payouts as a seller. Admins
 * transfer to it by hand. The holder is always the user's own name (see {@link #holderFor}), and a
 * changed account is only paid to after a cooling-off period, so a stolen login cannot quietly
 * redirect money.
 */
@Entity
@Table(name = "payout_accounts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PayoutAccount {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "bank_name", nullable = false, length = 100)
    private String bankName;

    @Column(name = "account_number", nullable = false, length = 30)
    private String accountNumber;

    @Column(name = "account_holder", nullable = false, length = 100)
    private String accountHolder;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** One line for the admin's transfer and the audit trail, e.g. "Vietcombank 0123456789 NGUYEN VAN A". */
    public String describe() {
        return bankName + " " + accountNumber + " " + accountHolder;
    }

    /** Vietnamese banks print the holder without accents in capitals: "Nguyễn Văn Ánh" becomes "NGUYEN VAN ANH". */
    public static String holderFor(String fullName) {
        String plain = java.text.Normalizer.normalize(fullName.replace('đ', 'd').replace('Đ', 'D'),
                java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return plain.strip().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
    }
}
