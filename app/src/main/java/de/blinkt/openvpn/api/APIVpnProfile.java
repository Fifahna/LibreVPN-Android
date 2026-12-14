package de.blinkt.openvpn.api;
import android.os.Parcel;
import android.os.Parcelable;
// Public IPC wire format: UUID, name, integer flag. Only UUID is used here.
public final class APIVpnProfile implements Parcelable {
    public final String mUUID, mName;
    private final int flag;
    private APIVpnProfile(Parcel p) { mUUID=p.readString(); mName=p.readString(); flag=p.readInt(); }
    public int describeContents(){return 0;}
    public void writeToParcel(Parcel p,int flags){p.writeString(mUUID);p.writeString(mName);p.writeInt(flag);}
    public static final Creator<APIVpnProfile> CREATOR=new Creator<APIVpnProfile>(){
        public APIVpnProfile createFromParcel(Parcel p){return new APIVpnProfile(p);}
        public APIVpnProfile[] newArray(int n){return new APIVpnProfile[n];}
    };
}
