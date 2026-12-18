package com.campusflow.wallet;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.campusflow.common.exception.ApiException;
import com.campusflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WalletIntegrationTest extends IntegrationTest {
    private static final String MINE = "/api/users/me/wallet";
    @Autowired WalletService service;
    @Autowired WalletQueries queries;

    @Test
    void protectedEndpointsAndJson() throws Exception {
        var student=registerVerifiedUser("WalletOwner");
        var admin=withRole(registerVerifiedUser("Finance"),"ROLE_ADMIN");
        mockMvc.perform(get(MINE)).andExpect(status().isUnauthorized());
        mockMvc.perform(as(admin,get(MINE))).andExpect(status().isForbidden());
        mockMvc.perform(as(registerUser("Unverified"),post(MINE+"/demo"))).andExpect(status().isForbidden());
        mockMvc.perform(as(student,post(MINE+"/demo"))).andExpect(status().isNoContent());
        assertThat(queries.member(student.id(),0).balance().available()).isEqualTo(500000);
        assertThatThrownBy(() -> service.demo(student.id())).isInstanceOf(ApiException.class);
    }
}
