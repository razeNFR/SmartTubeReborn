package com.liskovsoft.youtubeapi.lounge;

import com.liskovsoft.googlecommon.common.converters.jsonpath.WithJsonPathSkip;
import com.liskovsoft.youtubeapi.lounge.models.commands.CommandList;
import retrofit2.Call;
import retrofit2.http.Field;
import retrofit2.http.FieldMap;
import retrofit2.http.FormUrlEncoded;
import retrofit2.http.POST;
import retrofit2.http.Query;

import java.util.Map;

@WithJsonPathSkip
public interface CommandManager {
    @FormUrlEncoded
    @POST(BindParams.BIND_DATA_URL)
    Call<CommandList> getSessionData(@Query("name") String screenName,
                                     @Query("id") String deviceId,
                                     @Query("obfuscatedGaiaId") String obfuscatedGaiaId,
                                     @Query("loungeIdToken") String loungeToken,
                                     @Query("screenIdSecret") String screenIdSecret,
                                     @Query("enforce_screen_id_secret_validation") String enforceSecret,
                                     @Query("RID") String rid,
                                     @Query("CVER") String cver,
                                     @Query("cachedSessionState") String cachedSessionState,
                                     @Field("deviceInfo") String deviceInfo,
                                     @Field("discoveryDeviceId") String discoveryDeviceId,
                                     @Field("count") int count);

    @FormUrlEncoded
    @POST(BindParams.BIND_DATA_URL)
    Call<Void> postCommand(@Query("name") String screenName,
                           @Query("id") String deviceId,
                           @Query("obfuscatedGaiaId") String obfuscatedGaiaId,
                           @Query("loungeIdToken") String loungeToken,
                           @Query("SID") String sessionId,
                           @Query("gsessionid") String gSessionId,
                           @Query("screenIdSecret") String screenIdSecret,
                           @Query("enforce_screen_id_secret_validation") String enforceSecret,
                           @Query("RID") String rid,
                           @Query("AID") String aid,
                           @FieldMap Map<String, String> fields);
}
