package baosys.manager.app.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import baosys.manager.api.module.responses.CurrentUserResponse;
import baosys.manager.app.error.BusinessException;
import baosys.manager.app.services.UserAppService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class UserControllerTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldLoadCurrentUserFromAccessTokenSubject() {
        UserAppService userAppService = mock(UserAppService.class);
        authenticate("2001");
        when(userAppService.userIdForLogin(2001L)).thenReturn(1001L);
        CurrentUserResponse expected = new CurrentUserResponse(
            1001L,
            "admin",
            "admin",
            List.of("MGR", "MGR:user:list")
        );
        when(userAppService.currentUser(1001L)).thenReturn(expected);
        UserController controller = new UserController(userAppService);

        var response = controller.currentUser();

        assertThat(response.data()).isEqualTo(expected);
        verify(userAppService).currentUser(1001L);
    }

    @Test
    void shouldUseAuthenticatedSubjectAsDeleteOperator() {
        UserAppService service = mock(UserAppService.class);
        authenticate("2001");
        when(service.userIdForLogin(2001L)).thenReturn(9001L);
        new UserController(service).delete(1001L);
        verify(service).delete(1001L, 9001L);
    }

    @Test
    void shouldRejectMissingAuthenticationWithUnauthorizedBusinessException() {
        UserController controller = new UserController(mock(UserAppService.class));

        assertThatThrownBy(controller::currentUser)
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> {
                BusinessException business = (BusinessException) ex;
                assertThat(business.getCode()).isEqualTo("AUTH_401_001");
                assertThat(business.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
            });
    }

    private static void authenticate(String subject) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(subject, "n/a");
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
