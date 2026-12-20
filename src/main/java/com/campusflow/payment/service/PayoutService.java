package com.campusflow.payment.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.notification.service.NotificationDraft;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.payment.dto.PayoutAccountRequest;
import com.campusflow.payment.dto.PayoutAccountResponse;
import com.campusflow.payment.entity.PayoutAccount;
import com.campusflow.payment.repository.PayoutAccountRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bank account a user's wallet withdrawals are paid into (see {@link com.campusflow.wallet.WalletService}).
 * <p>
 * Safeguards: the account holder is the user's own name; every change is told to the owner; and a
 * changed account is only paid to after a cooling-off period, so a stolen login cannot quietly
 * redirect money.
 */
@Slf4j
@Service
public class PayoutService {

    private final PayoutAccountRepository accountRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final Duration coolingOff;

    public PayoutService(PayoutAccountRepository accountRepository, UserRepository userRepository,
            NotificationService notificationService,
            @Value("${app.payment.payout-account-cooling-off:0s}") Duration coolingOff) {
        this.accountRepository = accountRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.coolingOff = coolingOff;
    }

    // ------------------------------------------------------------------ the user's own account

    @Transactional(readOnly = true)
    public Optional<PayoutAccountResponse> myAccount(Long userId) {
        return accountRepository.findById(userId).map(account -> PayoutAccountResponse.from(account, coolingOff));
    }

    /**
     * Adds or changes the account. Every real change is told to the owner (so a stolen login that
     * redirects their money is noticed) and flagged to admins in the payout queue for a week.
     */
    @Transactional
    public PayoutAccountResponse saveMyAccount(Long userId, PayoutAccountRequest request) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        String bankName = request.bankName().strip().replaceAll("\\s+", " ");
        String number = request.accountNumber().strip();
        String holder = PayoutAccount.holderFor(user.getFullName());
        PayoutAccount account = accountRepository.findById(userId)
                .orElseGet(() -> PayoutAccount.builder().userId(userId).build());
        boolean changed = !bankName.equals(account.getBankName()) || !number.equals(account.getAccountNumber())
                || !holder.equals(account.getAccountHolder());
        if (changed) {
            account.setBankName(bankName);
            account.setAccountNumber(number);
            account.setAccountHolder(holder);
            account.setUpdatedAt(Instant.now());
            accountRepository.save(account);
            log.info("User {} changed their payout account", userId);
            notificationService.create(new NotificationDraft(user, NotificationType.PAYOUT_ACCOUNT_CHANGED,
                    "Tài khoản nhận tiền vừa được cập nhật",
                    "Tiền rút từ ví sẽ được chuyển vào " + bankName + " " + masked(number)
                            + ". Nếu không phải bạn thay đổi, hãy đổi mật khẩu và liên hệ Hỗ trợ ngay.",
                    null, null, null));
        }
        return PayoutAccountResponse.from(account, coolingOff);
    }

    /** Only the last 4 digits, as in the bank's own notifications. */
    private static String masked(String number) {
        return "****" + number.substring(Math.max(0, number.length() - 4));
    }
}
